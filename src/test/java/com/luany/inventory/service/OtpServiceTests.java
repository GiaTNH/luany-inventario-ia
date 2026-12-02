package com.luany.inventory.service;

import com.luany.inventory.model.CodigoOtp;
import com.luany.inventory.model.Usuario;
import com.luany.inventory.repository.CodigoOtpRepository;
import com.luany.inventory.repository.UsuarioRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OtpServiceTests {

    private static final Instant AHORA = Instant.parse("2026-12-01T18:00:00Z");
    private static final ZoneId ZONA = ZoneId.of("America/Lima");

    @Mock
    private CodigoOtpRepository otpRepository;

    @Mock
    private UsuarioRepository usuarioRepository;

    private PasswordEncoder passwordEncoder;
    private OtpService otpService;
    private Usuario usuario;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder();
        otpService = new OtpService(
                otpRepository, usuarioRepository, Clock.fixed(AHORA, ZONA), passwordEncoder);
        usuario = new Usuario();
        usuario.setId(7L);
        usuario.setEmail("empleado@luany.com");
        lenient().when(usuarioRepository.buscarPorIdParaActualizar(7L)).thenReturn(Optional.of(usuario));
    }

    @Test
    void generaOtpDeSeisDigitosYGuardaSoloHashVinculadoAlFlujo() {
        when(otpRepository.contarCreadosDesde(eq(usuario), any(LocalDateTime.class))).thenReturn(0L);
        AtomicReference<String> codigoEnviado = new AtomicReference<>();

        otpService.generarYPersistir(
                usuario, "flujo-1", "192.0.2.1",
                (destinatario, codigo) -> codigoEnviado.set(codigo));
        String codigo = codigoEnviado.get();

        assertTrue(codigo.matches("\\d{6}"));
        ArgumentCaptor<CodigoOtp> captor = ArgumentCaptor.forClass(CodigoOtp.class);
        verify(otpRepository).save(captor.capture());
        CodigoOtp otp = captor.getValue();
        assertNotEquals(codigo, otp.getCodigoHash());
        assertTrue(passwordEncoder.matches(codigo, otp.getCodigoHash()));
        assertEquals("flujo-1", otp.getAuthFlujoId());
        assertEquals(0, otp.getIntentosFallidos());
        assertEquals(otp.getCreadoEn().plusMinutes(5), otp.getExpiraEn());
        verify(otpRepository).invalidarTodos(eq(usuario), any(LocalDateTime.class));
    }

    @Test
    void noPermiteReenviarCuandoElFlujoYaFueInvalidado() {
        when(otpRepository.buscarActivoParaEstado(eq(usuario), eq("flujo-invalidado"), any()))
                .thenReturn(Optional.empty());

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> otpService.reenviarYPersistir(
                        usuario, "flujo-invalidado", "192.0.2.1",
                        (destinatario, codigo) -> fail("No debe enviar un OTP para un flujo invalidado")));

        assertEquals(HttpStatus.UNAUTHORIZED, error.getStatusCode());
        verify(otpRepository, never()).contarCreadosDesde(any(), any());
        verify(otpRepository, never()).save(any());
        verify(otpRepository, never()).invalidarTodos(any(), any());
    }

    @Test
    void reenvioConservaElFlujoVigenteYElControlDeCooldown() {
        when(otpRepository.buscarActivoParaEstado(eq(usuario), eq("flujo-vigente"), any()))
                .thenReturn(Optional.of(otpActivo("flujo-vigente", "123456")));
        when(otpRepository.contarCreadosDesde(eq(usuario), any(LocalDateTime.class))).thenReturn(0L);

        otpService.reenviarYPersistir(
                usuario, "flujo-vigente", "192.0.2.1", (destinatario, codigo) -> { });

        verify(otpRepository).contarCreadosDesde(eq(usuario), any(LocalDateTime.class));
        verify(otpRepository).invalidarTodos(eq(usuario), any(LocalDateTime.class));
        verify(otpRepository).save(any(CodigoOtp.class));
    }

    @Test
    void bloqueaReenvioAntesDeSesentaSegundosEnElServicio() {
        when(otpRepository.contarCreadosDesde(eq(usuario), any(LocalDateTime.class))).thenReturn(1L);

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> otpService.generarYPersistir(
                        usuario, "flujo-1", "192.0.2.1",
                        (destinatario, codigo) -> fail("No debe enviar antes de cumplir el intervalo")));

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, error.getStatusCode());
        verify(otpRepository, never()).save(any());
        verify(otpRepository, never()).invalidarTodos(any(), any());
    }

    @Test
    void falloDeCorreoNoInvalidaNiReemplazaElCodigoVigente() {
        when(otpRepository.contarCreadosDesde(eq(usuario), any(LocalDateTime.class))).thenReturn(0L);

        assertThrows(IllegalStateException.class,
                () -> otpService.generarYPersistir(
                        usuario, "flujo-1", "192.0.2.1",
                        (destinatario, codigo) -> {
                            throw new IllegalStateException("fallo simulado");
                        }));

        verify(otpRepository, never()).invalidarTodos(any(), any());
        verify(otpRepository, never()).save(any());
    }

    @Test
    void falloDeCorreoSeRegistraComoIntentoUsadoParaMantenerElCooldown() {
        otpService.registrarEnvioFallido(usuario, "flujo-1", "192.0.2.1");

        ArgumentCaptor<CodigoOtp> captor = ArgumentCaptor.forClass(CodigoOtp.class);
        verify(otpRepository).save(captor.capture());
        CodigoOtp intento = captor.getValue();
        assertEquals("flujo-1", intento.getAuthFlujoId());
        assertEquals(intento.getCreadoEn(), intento.getExpiraEn());
        assertEquals(intento.getCreadoEn(), intento.getUtilizadoEn());
        assertNotNull(intento.getCodigoHash());
        verify(otpRepository, never()).invalidarTodos(any(), any());
    }

    @Test
    void invalidaTodosLosCodigosPendientesDelUsuario() {
        otpService.invalidarPendientes(usuario);

        verify(usuarioRepository).buscarPorIdParaActualizar(usuario.getId());
        verify(otpRepository).invalidarTodos(
                eq(usuario), eq(LocalDateTime.now(Clock.fixed(AHORA, ZONA))));
    }

    @Test
    void persisteLosCincoIntentosIncorrectosYRechazaElSiguiente() {
        CodigoOtp otp = otpActivo("flujo-1", "123456");
        when(otpRepository.buscarActivoPorUsuarioYFlujo(eq(usuario), eq("flujo-1"), any()))
                .thenReturn(Optional.of(otp));

        for (int intento = 0; intento < 5; intento++) {
            ResponseStatusException error = assertThrows(ResponseStatusException.class,
                    () -> otpService.verificar(usuario, "flujo-1", "000000"));
            assertEquals(HttpStatus.UNAUTHORIZED, error.getStatusCode());
        }
        assertEquals(5, otp.getIntentosFallidos());

        ResponseStatusException bloqueado = assertThrows(ResponseStatusException.class,
                () -> otpService.verificar(usuario, "flujo-1", "000000"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, bloqueado.getStatusCode());
        assertEquals(5, otp.getIntentosFallidos());
    }

    @Test
    void rechazaCodigoExpiradoUsadoODeOtroProceso() {
        when(otpRepository.buscarActivoPorUsuarioYFlujo(eq(usuario), anyString(), any()))
                .thenReturn(Optional.empty());

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> otpService.verificar(usuario, "flujo-otro", "123456"));

        assertEquals(HttpStatus.UNAUTHORIZED, error.getStatusCode());
        verify(otpRepository).buscarActivoPorUsuarioYFlujo(
                eq(usuario), eq("flujo-otro"), any(LocalDateTime.class));
    }

    @Test
    void codigoCorrectoSeMarcaUsadoYNoPuedeRepetirse() {
        CodigoOtp otp = otpActivo("flujo-1", "123456");
        when(otpRepository.buscarActivoPorUsuarioYFlujo(eq(usuario), eq("flujo-1"), any()))
                .thenReturn(Optional.of(otp), Optional.empty());

        assertDoesNotThrow(() -> otpService.verificar(usuario, "flujo-1", "123456"));
        assertNotNull(otp.getUtilizadoEn());
        assertThrows(ResponseStatusException.class,
                () -> otpService.verificar(usuario, "flujo-1", "123456"));
    }

    @Test
    void estadoIncluyeElCooldownDeUnIntentoDeEnvioFallido() {
        LocalDateTime ahora = LocalDateTime.now(Clock.fixed(AHORA, ZONA));
        CodigoOtp otp = otpActivo("flujo-1", "123456");
        otp.setCreadoEn(ahora.minusSeconds(120));
        otp.setExpiraEn(ahora.plusMinutes(3));
        when(otpRepository.buscarActivoParaEstado(eq(usuario), eq("flujo-1"), any()))
                .thenReturn(Optional.of(otp));
        when(otpRepository.obtenerUltimaCreacionPorUsuario(usuario))
                .thenReturn(ahora.minusSeconds(10));

        OtpService.EstadoOtp estado = otpService.obtenerEstado(usuario, "flujo-1").orElseThrow();

        assertEquals(180, estado.vigenciaSegundos());
        assertEquals(50, estado.reenvioEnSegundos());
    }

    private CodigoOtp otpActivo(String flujo, String codigo) {
        CodigoOtp otp = new CodigoOtp();
        otp.setUsuario(usuario);
        otp.setAuthFlujoId(flujo);
        otp.setCodigoHash(passwordEncoder.encode(codigo));
        otp.setCreadoEn(LocalDateTime.now(Clock.fixed(AHORA, ZONA)));
        otp.setExpiraEn(LocalDateTime.now(Clock.fixed(AHORA, ZONA)).plusMinutes(5));
        return otp;
    }
}
