package com.luany.inventory.controller;

import com.luany.inventory.model.LoginRequest;
import com.luany.inventory.model.CambioPasswordRequest;
import com.luany.inventory.model.ActualizarPerfilRequest;
import com.luany.inventory.model.RegistroInicialRequest;
import com.luany.inventory.model.RestablecerPasswordRequest;
import com.luany.inventory.model.SolicitudRecuperacionPasswordRequest;
import com.luany.inventory.model.Usuario;
import com.luany.inventory.model.UsuarioResponse;
import com.luany.inventory.repository.UsuarioRepository;
import com.luany.inventory.service.AuthService;
import com.luany.inventory.service.CorreoService;
import com.luany.inventory.service.CorreoEnvioException;
import com.luany.inventory.service.OtpService;
import com.luany.inventory.service.RecuperacionPasswordService;
import com.luany.inventory.service.SeguridadService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Comparator;
import java.util.UUID;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    /** Clave de sesión donde se guarda el email pendiente de verificación OTP. */
    static final String SESSION_OTP_EMAIL = "otp_pending_email";
    static final String SESSION_OTP_FLOW = "otp_pending_flow";

    private final AuthService authService;
    private final RecuperacionPasswordService recuperacionPasswordService;
    private final SecurityContextRepository securityContextRepository;
    private final SessionRegistry sessionRegistry;
    private final OtpService otpService;
    private final CorreoService correoService;
    private final UsuarioRepository usuarioRepository;
    private final ObjectProvider<SeguridadService> seguridadProvider;

    @GetMapping("/csrf")
    public ResponseEntity<CsrfTokenResponse> csrfToken(CsrfToken csrfToken) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new CsrfTokenResponse(csrfToken.getToken(), csrfToken.getHeaderName()));
    }

    @GetMapping("/registro-inicial/disponible")
    public ResponseEntity<RegistroInicialDisponibilidadResponse> registroInicialDisponible() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new RegistroInicialDisponibilidadResponse(authService.registroInicialDisponible()));
    }

    @PostMapping("/registro-inicial")
    @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public UsuarioResponse registrarPrimerAdministrador(
            @Valid @RequestBody RegistroInicialRequest request) {
        return authService.registrarPrimerAdministrador(request);
    }

    @PostMapping("/solicitar-recuperacion")
    public RecuperacionPasswordResponse solicitarRecuperacion(
            @Valid @RequestBody SolicitudRecuperacionPasswordRequest request,
            HttpServletRequest httpRequest) {
        return new RecuperacionPasswordResponse(
                recuperacionPasswordService.solicitarRecuperacion(request, httpRequest.getRemoteAddr()));
    }

    @PostMapping("/restablecer-password")
    public RecuperacionPasswordResponse restablecerPassword(
            @Valid @RequestBody RestablecerPasswordRequest request) {
        return new RecuperacionPasswordResponse(
                recuperacionPasswordService.restablecerPassword(request));
    }

    /**
     * Paso 1 del 2FA: valida credenciales y envía el OTP al correo.
     * No crea sesión autenticada. Guarda el email en la sesión HTTP bajo una clave
     * no autenticada para que el paso 2 pueda identificar al usuario.
     */
    @PostMapping("/login")
    public ResponseEntity<OtpEnviadoResponse> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest,
            Authentication authentication) {

        if (authentication != null
                && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Cierra la sesión actual antes de iniciar otro proceso.");
        }

        String ip = httpRequest.getRemoteAddr();
        HttpSession sesion = httpRequest.getSession(true);
        String emailPendienteAnterior = (String) sesion.getAttribute(SESSION_OTP_EMAIL);
        String authFlujoAnterior = (String) sesion.getAttribute(SESSION_OTP_FLOW);
        String authFlujoId = UUID.randomUUID().toString();
        Usuario usuario;
        try {
            usuario = authService.iniciarVerificacionOtp(request, authFlujoId, ip);
        } catch (CorreoEnvioException e) {
            authService.registrarEnvioOtpFallido(request.getEmail(), authFlujoId, ip);
            // Si el correo falla, no revelamos el motivo al cliente
            SeguridadService seguridad = seguridadProvider.getIfAvailable();
            if (seguridad != null) {
                seguridad.registrarAuditoria(request.getEmail(), "OTP_CORREO_FALLIDO",
                        "ERROR", ip, "No se pudo enviar el OTP por correo");
            }
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No se pudo enviar el código de verificación. Intenta nuevamente.");
        }

        if (emailPendienteAnterior != null && authFlujoAnterior != null
                && !emailPendienteAnterior.equals(usuario.getEmail())) {
            usuarioRepository.buscarPorEmail(emailPendienteAnterior)
                    .ifPresent(usuarioAnterior ->
                            otpService.invalidarFlujo(usuarioAnterior, authFlujoAnterior));
        }
        sesion.setAttribute(SESSION_OTP_EMAIL, usuario.getEmail());
        sesion.setAttribute(SESSION_OTP_FLOW, authFlujoId);

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(respuestaOtp(usuario, authFlujoId));
    }

    @GetMapping("/otp/pendiente")
    public ResponseEntity<OtpEnviadoResponse> otpPendiente(HttpServletRequest httpRequest) {
        HttpSession sesion = httpRequest.getSession(false);
        if (sesion == null) {
            return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        }

        String emailPendiente = (String) sesion.getAttribute(SESSION_OTP_EMAIL);
        String authFlujoId = (String) sesion.getAttribute(SESSION_OTP_FLOW);
        if (emailPendiente == null || authFlujoId == null) {
            return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        }

        return usuarioRepository.buscarPorEmail(emailPendiente)
                .flatMap(usuario -> otpService.obtenerEstado(usuario, authFlujoId)
                        .map(estado -> ResponseEntity.ok()
                                .cacheControl(CacheControl.noStore())
                                .body(new OtpEnviadoResponse(
                                        enmascararCorreo(usuario.getEmail()),
                                        estado.vigenciaSegundos(),
                                        estado.reenvioEnSegundos()))))
                .orElseGet(() ->
                        ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build());
    }

    /**
     * Paso 2 del 2FA: verifica el código OTP y completa la autenticación.
     */
    @Transactional(noRollbackFor = ResponseStatusException.class)
    @PostMapping("/otp/verificar")
    public UsuarioResponse verificarOtp(
            @Valid @RequestBody VerificarOtpRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {

        HttpSession sesion = httpRequest.getSession(false);
        String emailPendiente = sesion != null
                ? (String) sesion.getAttribute(SESSION_OTP_EMAIL)
                : null;
        String authFlujoId = sesion != null
                ? (String) sesion.getAttribute(SESSION_OTP_FLOW)
                : null;

        if (emailPendiente == null || authFlujoId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "No hay una verificación pendiente. Inicia sesión nuevamente.");
        }

        Usuario usuario = usuarioRepository.buscarPorEmailParaActualizar(emailPendiente)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                        "No hay una verificación pendiente. Inicia sesión nuevamente."));

        String ip = httpRequest.getRemoteAddr();
        authService.validarAccesoSegundoFactor(usuario.getEmail(), ip);
        try {
            otpService.verificar(usuario, authFlujoId, request.getCodigo());
        } catch (ResponseStatusException error) {
            if (error instanceof OtpService.CodigoIncorrectoException) {
                authService.registrarFalloOtp(usuario.getEmail(), ip);
            } else {
                SeguridadService seguridad = seguridadProvider.getIfAvailable();
                if (seguridad != null) {
                    seguridad.registrarAuditoria(usuario.getEmail(), "OTP_RECHAZADO",
                            "DENEGADO", ip,
                            "El código OTP fue incorrecto, venció o ya no es válido");
                }
            }
            throw error;
        }

        // OTP correcto: limpiar estado pendiente
        sesion.removeAttribute(SESSION_OTP_EMAIL);
        sesion.removeAttribute(SESSION_OTP_FLOW);
        authService.registrarAutenticacionCompleta(usuario.getEmail(), httpRequest.getRemoteAddr());

        // Registrar login exitoso en servicios de seguridad
        SeguridadService seguridad = seguridadProvider.getIfAvailable();
        if (seguridad != null) {
            seguridad.registrarAuditoria(usuario.getEmail(), "LOGIN_2FA_EXITOSO",
                    "EXITOSO", httpRequest.getRemoteAddr(), "Verificación OTP completada");
        }

        UsuarioResponse respuesta = new UsuarioResponse(
                usuario.getId(), usuario.getNombre(), usuario.getEmail(),
                usuario.getRol(), usuario.isDebeCambiarPassword());

        // Crear sesión autenticada
        httpRequest.getSession(true);
        httpRequest.changeSessionId();
        String sessionId = httpRequest.getSession().getId();
        programarLimpiezaDeSesionSiHayRollback(httpRequest, sessionId);
        actualizarAutenticacion(respuesta, httpRequest, httpResponse);
        programarLimiteSesiones(usuario.getEmail(), sessionId);

        return respuesta;
    }

    /**
     * Reenvía el OTP al correo del usuario con sesión pendiente.
     * Respeta la restricción de 60 segundos entre reenvíos.
     */
    @PostMapping("/otp/reenviar")
    public ResponseEntity<OtpEnviadoResponse> reenviarOtp(
            HttpServletRequest httpRequest) {

        HttpSession sesion = httpRequest.getSession(false);
        String emailPendiente = sesion != null
                ? (String) sesion.getAttribute(SESSION_OTP_EMAIL)
                : null;
        String authFlujoId = sesion != null
                ? (String) sesion.getAttribute(SESSION_OTP_FLOW)
                : null;

        if (emailPendiente == null || authFlujoId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "No hay una verificación pendiente. Inicia sesión nuevamente.");
        }

        Usuario usuario = usuarioRepository.buscarPorEmail(emailPendiente)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                        "No hay una verificación pendiente. Inicia sesión nuevamente."));

        String ip = httpRequest.getRemoteAddr();
        authService.validarAccesoSegundoFactor(usuario.getEmail(), ip);
        try {
            otpService.reenviarYPersistir(usuario, authFlujoId, ip,
                    (usuarioOtp, codigo) ->
                            correoService.enviarOtp(
                                    usuarioOtp.getEmail(), usuarioOtp.getNombre(), codigo));
        } catch (CorreoEnvioException e) {
            otpService.registrarEnvioFallido(usuario, authFlujoId, ip);
            SeguridadService seguridad = seguridadProvider.getIfAvailable();
            if (seguridad != null) {
                seguridad.registrarAuditoria(usuario.getEmail(), "OTP_CORREO_FALLIDO",
                        "ERROR", ip, "No se pudo enviar el OTP por correo");
            }
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No se pudo enviar el código de verificación. Intenta nuevamente.");
        }

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(respuestaOtp(usuario, authFlujoId));
    }

    @PostMapping("/otp/cancelar")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancelarOtp(HttpServletRequest httpRequest) {
        HttpSession sesion = httpRequest.getSession(false);
        if (sesion == null) return;

        String emailPendiente = (String) sesion.getAttribute(SESSION_OTP_EMAIL);
        String authFlujoId = (String) sesion.getAttribute(SESSION_OTP_FLOW);
        if (emailPendiente != null && authFlujoId != null) {
            usuarioRepository.buscarPorEmail(emailPendiente).ifPresent(
                    usuario -> otpService.invalidarFlujo(usuario, authFlujoId));
        }
        sesion.removeAttribute(SESSION_OTP_EMAIL);
        sesion.removeAttribute(SESSION_OTP_FLOW);
    }

    @GetMapping("/me")
    public UsuarioResponse me(Authentication authentication) {
        return authService.obtenerUsuarioAutenticado(authentication.getName());
    }

    @PutMapping("/me/perfil")
    public UsuarioResponse actualizarPerfil(
            @Valid @RequestBody ActualizarPerfilRequest request,
            Authentication authentication) {
        return authService.actualizarPerfil(authentication.getName(), request);
    }

    @PostMapping("/cambiar-password")
    public UsuarioResponse cambiarPassword(
            @Valid @RequestBody CambioPasswordRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        boolean cambioObligatorio = authentication.getAuthorities().stream()
                .anyMatch(authority -> "PASSWORD_CHANGE_REQUIRED".equals(authority.getAuthority()));
        HttpSession sesion = httpRequest.getSession(false);
        if (sesion == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "La sesión ya no es válida");
        }
        UsuarioResponse usuario = authService.cambiarPassword(
                authentication.getName(), request, sesion.getId());
        if (cambioObligatorio) {
            actualizarAutenticacion(usuario, httpRequest, httpResponse);
        }
        return usuario;
    }

    private void actualizarAutenticacion(
            UsuarioResponse usuario,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        String authority = usuario.debeCambiarPassword()
                ? "PASSWORD_CHANGE_REQUIRED"
                : "ROLE_" + usuario.rol();
        var authentication = new UsernamePasswordAuthenticationToken(
                usuario.email(),
                null,
                List.of(new SimpleGrantedAuthority(authority)));
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, httpRequest, httpResponse);
        sessionRegistry.registerNewSession(httpRequest.getSession(true).getId(), usuario.email());
    }

    private void limitarSesiones(String email, String sessionIdActual) {
        var sesiones = sessionRegistry.getAllSessions(email, false).stream()
                .filter(sesion -> !sesion.getSessionId().equals(sessionIdActual))
                .sorted(Comparator.comparing(
                        org.springframework.security.core.session.SessionInformation::getLastRequest))
                .toList();
        int excedentes = sesiones.size() - ConfiguracionSeguridad.MAX_SESIONES_POR_USUARIO + 1;
        sesiones.stream().limit(Math.max(excedentes, 0))
                .forEach(org.springframework.security.core.session.SessionInformation::expireNow);
    }

    private void programarLimiteSesiones(String email, String sessionId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            limitarSiLaSesionSigueActiva(email, sessionId);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                limitarSiLaSesionSigueActiva(email, sessionId);
            }
        });
    }

    private void programarLimpiezaDeSesionSiHayRollback(
            HttpServletRequest httpRequest, String sessionId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == TransactionSynchronization.STATUS_COMMITTED) {
                    return;
                }
                sessionRegistry.removeSessionInformation(sessionId);
                SecurityContextHolder.clearContext();
                HttpSession sesion = httpRequest.getSession(false);
                if (sesion != null) {
                    sesion.invalidate();
                }
            }
        });
    }

    private void limitarSiLaSesionSigueActiva(String email, String sessionId) {
        var sesionActual = sessionRegistry.getSessionInformation(sessionId);
        if (sesionActual != null && !sesionActual.isExpired()) {
            limitarSesiones(email, sessionId);
        }
    }

    private static String enmascararCorreo(String email) {
        int arroba = email.indexOf('@');
        if (arroba <= 1) return "***" + email.substring(arroba);
        String local = email.substring(0, arroba);
        String visible = local.substring(0, Math.min(2, local.length()));
        return visible + "***" + email.substring(arroba);
    }

    private OtpEnviadoResponse respuestaOtp(Usuario usuario, String authFlujoId) {
        OtpService.EstadoOtp estado = otpService.obtenerEstado(usuario, authFlujoId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                        "El código de verificación venció. Inicia el proceso nuevamente."));
        return new OtpEnviadoResponse(enmascararCorreo(usuario.getEmail()),
                estado.vigenciaSegundos(), estado.reenvioEnSegundos());
    }

    public record CsrfTokenResponse(String token, String headerName) {}
    public record RegistroInicialDisponibilidadResponse(boolean disponible) {}
    public record RecuperacionPasswordResponse(String mensaje) {}
    public record OtpEnviadoResponse(
            String correoEnmascarado,
            long vigenciaSegundos,
            long reenvioEnSegundos) {}

    public static class VerificarOtpRequest {
        @NotBlank(message = "El código es obligatorio")
        @Size(min = 6, max = 6, message = "El código debe tener 6 dígitos")
        @Pattern(regexp = "\\d{6}", message = "El código debe tener 6 dígitos")
        private String codigo;

        public String getCodigo() { return codigo; }
        public void setCodigo(String codigo) { this.codigo = codigo; }
    }
}
