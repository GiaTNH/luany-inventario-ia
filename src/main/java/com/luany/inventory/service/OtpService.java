package com.luany.inventory.service;

import com.luany.inventory.model.CodigoOtp;
import com.luany.inventory.model.Usuario;
import com.luany.inventory.repository.CodigoOtpRepository;
import com.luany.inventory.repository.UsuarioRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Optional;
import java.util.function.BiConsumer;

@Service
@RequiredArgsConstructor
public class OtpService {

    static final int VIGENCIA_MINUTOS = 5;
    static final int MAX_INTENTOS = 5;
    static final int REENVIO_SEGUNDOS = 60;

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final CodigoOtpRepository otpRepository;
    private final UsuarioRepository usuarioRepository;
    private final Clock clock;
    private final PasswordEncoder passwordEncoder;

    /**
     * Envía el código antes de reemplazar el reto vigente. Si el envío falla, la
     * transacción no invalida el código que el usuario todavía puede tener.
     */
    @Transactional
    public void generarYPersistir(
            Usuario usuario,
            String authFlujoId,
            String ip,
            BiConsumer<Usuario, String> enviarCodigo) {
        generarYPersistir(usuario, authFlujoId, ip, enviarCodigo, false);
    }

    @Transactional
    public void reenviarYPersistir(
            Usuario usuario,
            String authFlujoId,
            String ip,
            BiConsumer<Usuario, String> enviarCodigo) {
        generarYPersistir(usuario, authFlujoId, ip, enviarCodigo, true);
    }

    private void generarYPersistir(
            Usuario usuario,
            String authFlujoId,
            String ip,
            BiConsumer<Usuario, String> enviarCodigo,
            boolean requiereFlujoActivo) {
        LocalDateTime solicitud = LocalDateTime.now(clock);
        usuario = usuarioRepository.buscarPorIdParaActualizar(usuario.getId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "No se pudo iniciar la verificación."));

        if (requiereFlujoActivo
                && otpRepository.buscarActivoParaEstado(usuario, authFlujoId, solicitud).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "No hay una verificación pendiente. Inicia sesión nuevamente.");
        }

        long recientes = otpRepository.contarCreadosDesde(
                usuario, solicitud.minusSeconds(REENVIO_SEGUNDOS));
        if (recientes > 0) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Debes esperar " + REENVIO_SEGUNDOS + " segundos antes de solicitar un nuevo código.");
        }

        String codigo = generarCodigo();
        enviarCodigo.accept(usuario, codigo);

        LocalDateTime creadoEn = LocalDateTime.now(clock);
        otpRepository.invalidarTodos(usuario, creadoEn);
        CodigoOtp otp = new CodigoOtp();
        otp.setUsuario(usuario);
        otp.setCodigoHash(passwordEncoder.encode(codigo));
        otp.setAuthFlujoId(authFlujoId);
        otp.setCreadoEn(creadoEn);
        otp.setExpiraEn(creadoEn.plusMinutes(VIGENCIA_MINUTOS));
        otp.setIpSolicitud(ip);
        otpRepository.save(otp);
    }

    @Transactional
    public void registrarEnvioFallido(Usuario usuario, String authFlujoId, String ip) {
        LocalDateTime ahora = LocalDateTime.now(clock);
        usuario = usuarioRepository.buscarPorIdParaActualizar(usuario.getId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "No se pudo iniciar la verificación."));

        CodigoOtp intentoFallido = new CodigoOtp();
        intentoFallido.setUsuario(usuario);
        intentoFallido.setCodigoHash(passwordEncoder.encode(generarCodigo()));
        intentoFallido.setAuthFlujoId(authFlujoId);
        intentoFallido.setCreadoEn(ahora);
        intentoFallido.setExpiraEn(ahora);
        intentoFallido.setUtilizadoEn(ahora);
        intentoFallido.setIpSolicitud(ip);
        otpRepository.save(intentoFallido);
    }

    /**
     * Verifica el código OTP introducido por el usuario.
     * Lanza HTTP 401 si es incorrecto, expirado o ya utilizado.
     * Lanza HTTP 429 si se superaron los intentos máximos.
     */
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public void verificar(Usuario usuario, String authFlujoId, String codigoIngresado) {
        LocalDateTime ahora = LocalDateTime.now(clock);
        usuario = usuarioRepository.buscarPorIdParaActualizar(usuario.getId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "El código no es válido o ha expirado."));

        CodigoOtp otp = otpRepository.buscarActivoPorUsuarioYFlujo(usuario, authFlujoId, ahora)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "El código no es válido o ha expirado."));

        if (otp.getIntentosFallidos() >= MAX_INTENTOS) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Se superó el número máximo de intentos. Solicita un nuevo código.");
        }

        if (!passwordEncoder.matches(codigoIngresado, otp.getCodigoHash())) {
            otp.setIntentosFallidos(otp.getIntentosFallidos() + 1);
            otpRepository.save(otp);
            throw new CodigoIncorrectoException();
        }

        // Marcar como utilizado
        otp.setUtilizadoEn(ahora);
        otpRepository.save(otp);
    }

    @Transactional
    public void invalidarFlujo(Usuario usuario, String authFlujoId) {
        usuario = usuarioRepository.buscarPorIdParaActualizar(usuario.getId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "No se pudo cancelar la verificación."));
        otpRepository.invalidarFlujo(usuario, authFlujoId, LocalDateTime.now(clock));
    }

    @Transactional
    public void invalidarPendientes(Usuario usuario) {
        usuario = usuarioRepository.buscarPorIdParaActualizar(usuario.getId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "No se pudo invalidar la verificación."));
        otpRepository.invalidarTodos(usuario, LocalDateTime.now(clock));
    }

    @Transactional(readOnly = true)
    public Optional<EstadoOtp> obtenerEstado(Usuario usuario, String authFlujoId) {
        LocalDateTime ahora = LocalDateTime.now(clock);
        return otpRepository.buscarActivoParaEstado(usuario, authFlujoId, ahora)
                .map(otp -> {
                    LocalDateTime ultimoIntento = otpRepository.obtenerUltimaCreacionPorUsuario(usuario);
                    LocalDateTime reenvioDisponible = otp.getCreadoEn()
                            .plusSeconds(REENVIO_SEGUNDOS);
                    if (ultimoIntento != null) {
                        LocalDateTime limiteUltimoIntento = ultimoIntento
                                .plusSeconds(REENVIO_SEGUNDOS);
                        if (limiteUltimoIntento.isAfter(reenvioDisponible)) {
                            reenvioDisponible = limiteUltimoIntento;
                        }
                    }
                    return new EstadoOtp(
                            segundosRestantes(ahora, otp.getExpiraEn()),
                            segundosRestantes(ahora, reenvioDisponible));
                });
    }

    private String generarCodigo() {
        return String.format(Locale.ROOT, "%06d", SECURE_RANDOM.nextInt(1_000_000));
    }

    private long segundosRestantes(LocalDateTime ahora, LocalDateTime limite) {
        long milisegundos = Duration.between(ahora, limite).toMillis();
        return Math.max(0, (milisegundos + 999) / 1000);
    }

    public record EstadoOtp(long vigenciaSegundos, long reenvioEnSegundos) {
    }

    public static final class CodigoIncorrectoException extends ResponseStatusException {
        private static final long serialVersionUID = 1L;

        public CodigoIncorrectoException() {
            super(HttpStatus.UNAUTHORIZED, "El código no es válido o ha expirado.");
        }
    }
}
