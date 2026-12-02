package com.luany.inventory.service;

import com.luany.inventory.model.*;
import com.luany.inventory.repository.UsuarioRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

@Service
public class AuthService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final String MAYUSCULAS = "ABCDEFGHJKMNPQRSTUVWXYZ";
    private static final String MINUSCULAS = "abcdefghjkmnpqrstuvwxyz";
    private static final String DIGITOS = "23456789";
    private static final String SIMBOLOS = "!@#$%&*+-_";
    private static final String CARACTERES_PASSWORD = MAYUSCULAS + MINUSCULAS + DIGITOS + SIMBOLOS;

    private final UsuarioRepository usuarioRepository;
    private final PasswordEncoder passwordEncoder;
    private final CorreoService correoService;
    private final JdbcTemplate jdbcTemplate;
    private final NotificacionTrasCommit notificacionTrasCommit;
    private final IntentosAutenticacionService intentosAutenticacionService;
    private final SeguridadService seguridadService;
    private final BloqueoIpService bloqueoIpService;
    private final OtpService otpService;
    private final SessionRegistry sessionRegistry;

    @Autowired
    public AuthService(
            UsuarioRepository usuarioRepository,
            PasswordEncoder passwordEncoder,
            CorreoService correoService,
            JdbcTemplate jdbcTemplate,
            NotificacionTrasCommit notificacionTrasCommit,
            IntentosAutenticacionService intentosAutenticacionService,
            SeguridadService seguridadService,
            BloqueoIpService bloqueoIpService,
            OtpService otpService,
            SessionRegistry sessionRegistry) {
        this.usuarioRepository = usuarioRepository;
        this.passwordEncoder = passwordEncoder;
        this.correoService = correoService;
        this.jdbcTemplate = jdbcTemplate;
        this.notificacionTrasCommit = notificacionTrasCommit;
        this.intentosAutenticacionService = intentosAutenticacionService;
        this.seguridadService = seguridadService;
        this.bloqueoIpService = bloqueoIpService;
        this.otpService = otpService;
        this.sessionRegistry = sessionRegistry;
    }

    @Transactional(readOnly = true)
    public boolean registroInicialDisponible() {
        Boolean controlDisponible = jdbcTemplate.query(
                "SELECT completado FROM registro_inicial WHERE id = 1",
                resultSet -> resultSet.next() && !resultSet.getBoolean("completado"));
        return Boolean.TRUE.equals(controlDisponible) && usuarioRepository.count() == 0;
    }

    @Transactional
    public UsuarioResponse registrarPrimerAdministrador(RegistroInicialRequest request) {
        if (!Objects.equals(request.getPassword(), request.getConfirmarPassword())) {
            throw new IllegalArgumentException("La contraseña y su confirmación no coinciden");
        }

        String password = request.getPassword();
        PoliticaPassword.validar(password);

        int controlActualizado = jdbcTemplate.update(
                "UPDATE registro_inicial SET completado = TRUE " +
                        "WHERE id = 1 AND completado = FALSE");
        if (controlActualizado != 1) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "El registro inicial no está disponible");
        }

        if (usuarioRepository.count() != 0) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "El registro inicial no está disponible");
        }

        Usuario administrador = new Usuario();
        administrador.setNombre(request.getNombre().trim());
        administrador.setEmail(request.getEmail().trim().toLowerCase(Locale.ROOT));
        administrador.setNombreUsuario(generarNombreUsuario(administrador.getNombre()));
        administrador.setPassword(passwordEncoder.encode(password));
        administrador.setRol("ADMIN");
        administrador.setDebeCambiarPassword(false);

        return aRespuesta(usuarioRepository.saveAndFlush(administrador));
    }

    @Transactional
    public ResultadoNotificacion<UsuarioCreadoResponse> crearEmpleado(CrearEmpleadoRequest request) {
        String email = request.getEmail().trim().toLowerCase();
        String rol = request.getRol() == null ? "EMPLEADO" : request.getRol().trim();
        if (!Set.of("ADMIN", "EMPLEADO").contains(rol)) {
            throw new IllegalArgumentException("El rol debe ser ADMIN o EMPLEADO");
        }

        if (usuarioRepository.buscarPorEmail(email).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Ya existe un usuario con ese correo");
        }

        String passwordTemporal = generarPasswordTemporal();
        Usuario usuario = new Usuario();
        usuario.setNombre(request.getNombre().trim());
        if (request.getApellido() != null && !request.getApellido().isBlank()) {
            usuario.setApellido(request.getApellido().trim());
        }
        usuario.setEmail(email);
        usuario.setNombreUsuario(generarNombreUsuario(usuario.getNombre()));
        usuario.setPassword(passwordEncoder.encode(passwordTemporal));
        usuario.setRol(rol);
        usuario.setDebeCambiarPassword(true);
        usuarioRepository.saveAndFlush(usuario);
        if (seguridadService != null) {
            seguridadService.registrarAuditoria(usuario.getEmail(),
                    "CREACION_USUARIO", "EXITOSO", null,
                    "Cuenta creada por administración");
        }
        ResultadoNotificacion<UsuarioCreadoResponse> resultado = new ResultadoNotificacion<>(
                new UsuarioCreadoResponse(aRespuesta(usuario), usuario.getNombreUsuario()), true);
        notificacionTrasCommit.registrar(
                "bienvenida",
                () -> correoService.enviarBienvenida(
                        email, usuario.getNombre(), usuario.getNombreUsuario(), passwordTemporal),
                resultado::marcarNotificacionAceptada);
        return resultado;
    }

    /**
     * Valida credenciales para el primer paso del 2FA.
     * No crea sesión autenticada; solo devuelve el usuario si las credenciales son correctas.
     * El controlador debe generar y enviar el OTP tras llamar a este método.
     */
    @Transactional
    public Usuario iniciarVerificacionOtp(LoginRequest request, String authFlujoId, String ip) {
        String email = request.getEmail().trim().toLowerCase(Locale.ROOT);
        if (bloqueoIpService != null) {
            bloqueoIpService.verificar(ip);
        }
        if (intentosAutenticacionService != null) {
            intentosAutenticacionService.verificarLogin(email, ip);
        }
        Usuario usuario = usuarioRepository.buscarPorEmailParaActualizar(email).orElse(null);
        if (seguridadService != null) {
            String bloqueo = seguridadService.verificarBloqueo(email);
            if (bloqueo != null) {
                seguridadService.registrarAuditoria(email, "LOGIN_RECHAZADO_BLOQUEO",
                        "BLOQUEADO", ip, bloqueo);
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, bloqueo);
            }
        }
        boolean validas = usuario != null
                && passwordEncoder.matches(request.getPassword(), usuario.getPassword())
                && !"INACTIVO".equalsIgnoreCase(usuario.getEstado());
        if (!validas) {
            if (intentosAutenticacionService != null) {
                intentosAutenticacionService.registrarLoginFallido(email, ip);
            }
            if (seguridadService != null) {
                seguridadService.registrarFallido(email, ip);
            }
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "Correo o contraseña incorrectos.");
        }

        otpService.generarYPersistir(usuario, authFlujoId, ip,
                (usuarioOtp, codigo) ->
                        correoService.enviarOtp(
                                usuarioOtp.getEmail(), usuarioOtp.getNombre(), codigo));
        return usuario;
    }

    public void registrarEnvioOtpFallido(String email, String authFlujoId, String ip) {
        Usuario usuario = usuarioRepository.buscarPorEmail(email.trim().toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "No se pudo registrar el envío del código."));
        otpService.registrarEnvioFallido(usuario, authFlujoId, ip);
    }

    public void registrarAutenticacionCompleta(String email, String ip) {
        if (intentosAutenticacionService != null) {
            SesionesAutenticadas.despuesDelCommit(
                    () -> intentosAutenticacionService.registrarLoginExitoso(email));
        }
        if (seguridadService != null) {
            seguridadService.registrarExitoso(email, ip);
        }
    }

    public void registrarFalloOtp(String email, String ip) {
        if (seguridadService != null) {
            seguridadService.registrarFalloOtp(email, ip);
        }
    }

    public void validarAccesoSegundoFactor(String email, String ip) {
        if (bloqueoIpService != null) {
            bloqueoIpService.verificar(ip);
        }
        if (intentosAutenticacionService != null) {
            intentosAutenticacionService.verificarLogin(email, ip);
        }
        if (seguridadService != null) {
            String bloqueo = seguridadService.verificarBloqueo(email);
            if (bloqueo != null) {
                seguridadService.registrarAuditoria(email, "LOGIN_2FA_RECHAZADO",
                        "BLOQUEADO", ip, bloqueo);
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, bloqueo);
            }
        }
    }

    @Transactional(readOnly = true)
    public UsuarioResponse obtenerUsuarioAutenticado(String email) {
        Usuario usuario = usuarioRepository.buscarPorEmail(email)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "La sesión ya no es válida"));
        return aRespuesta(usuario);
    }

    @Transactional
    public UsuarioResponse actualizarPerfil(String email, ActualizarPerfilRequest request) {
        Usuario usuario = usuarioRepository.buscarPorEmail(email)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Usuario no encontrado"));
        usuario.setNombre(request.getNombre().trim());
        return aRespuesta(usuarioRepository.save(usuario));
    }
    @Transactional
    public UsuarioResponse cambiarPassword(String email, CambioPasswordRequest request) {
        return cambiarPassword(email, request, null);
    }

    @Transactional
    public UsuarioResponse cambiarPassword(
            String email, CambioPasswordRequest request, String sessionIdExceptuado) {
        Usuario usuario = usuarioRepository.buscarPorEmailParaActualizar(email)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "La sesión ya no es válida"));

        if (!Objects.equals(request.getNuevaPassword(), request.getConfirmarPassword())) {
            throw new IllegalArgumentException("La contraseña y su confirmación no coinciden");
        }

        String nuevaPassword = request.getNuevaPassword();
        PoliticaPassword.validar(nuevaPassword);

        if (!usuario.isDebeCambiarPassword()) {
            String passwordActual = request.getPasswordActual();
            if (passwordActual == null || passwordActual.isBlank()) {
                throw new IllegalArgumentException("Ingresa tu contraseña actual");
            }
            if (passwordActual.getBytes(StandardCharsets.UTF_8).length > 72
                    || !passwordEncoder.matches(passwordActual, usuario.getPassword())) {
                throw new IllegalArgumentException("La contraseña actual es incorrecta");
            }
        }

        if (passwordEncoder.matches(nuevaPassword, usuario.getPassword())) {
            throw new IllegalArgumentException(
                    "La nueva contraseña debe ser diferente a la actual");
        }

        usuario.setPassword(passwordEncoder.encode(nuevaPassword));
        usuario.setDebeCambiarPassword(false);
        usuarioRepository.save(usuario);
        otpService.invalidarPendientes(usuario);
        if (seguridadService != null) {
            seguridadService.registrarAuditoria(email, "CAMBIO_PASSWORD",
                    "EXITOSO", null, "Contraseña cambiada desde la cuenta");
        }
        SesionesAutenticadas.expirarDespuesDelCommit(
                sessionRegistry, email, sessionIdExceptuado);

        return aRespuesta(usuario);
    }

    private UsuarioResponse aRespuesta(Usuario u) {
        return new UsuarioResponse(u.getId(), u.getNombre(), u.getEmail(), u.getRol(), u.isDebeCambiarPassword());
    }

    private String generarPasswordTemporal() {
        char[] password = new char[16];
        password[0] = MAYUSCULAS.charAt(SECURE_RANDOM.nextInt(MAYUSCULAS.length()));
        password[1] = MINUSCULAS.charAt(SECURE_RANDOM.nextInt(MINUSCULAS.length()));
        password[2] = DIGITOS.charAt(SECURE_RANDOM.nextInt(DIGITOS.length()));
        password[3] = SIMBOLOS.charAt(SECURE_RANDOM.nextInt(SIMBOLOS.length()));
        for (int indice = 4; indice < password.length; indice++) {
            password[indice] = CARACTERES_PASSWORD.charAt(SECURE_RANDOM.nextInt(CARACTERES_PASSWORD.length()));
        }
        for (int indice = password.length - 1; indice > 0; indice--) {
            int otroIndice = SECURE_RANDOM.nextInt(indice + 1);
            char temporal = password[indice];
            password[indice] = password[otroIndice];
            password[otroIndice] = temporal;
        }
        return new String(password);
    }

    private String generarNombreUsuario(String nombre) {
        String base = Normalizer.normalize(nombre, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", ".")
                .replaceAll("^\\.+|\\.+$", "");
        if (base.isBlank()) base = "empleado";
        base = base.substring(0, Math.min(base.length(), 80));

        String candidato = base;
        int sufijo = 2;
        while (usuarioRepository.existsByNombreUsuario(candidato)) {
            String finalSufijo = "." + sufijo++;
            candidato = base.substring(0, Math.min(base.length(), 100 - finalSufijo.length()))
                    + finalSufijo;
        }
        return candidato;
    }
}
