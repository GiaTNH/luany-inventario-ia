package com.luany.inventory;

import com.luany.inventory.model.CrearEmpleadoRequest;
import com.luany.inventory.model.CambioPasswordRequest;
import com.luany.inventory.model.LoginRequest;
import com.luany.inventory.repository.UsuarioRepository;
import com.luany.inventory.repository.RecuperacionPasswordTokenRepository;
import com.luany.inventory.repository.CodigoOtpRepository;
import com.luany.inventory.service.AuthService;
import com.luany.inventory.service.CorreoEnvioException;
import com.luany.inventory.service.CorreoService;
import com.luany.inventory.service.BloqueoIpService;
import com.luany.inventory.service.RecuperacionPasswordService;
import com.luany.inventory.model.RegistroInicialRequest;
import com.luany.inventory.model.RecuperacionPasswordToken;
import com.luany.inventory.model.RestablecerPasswordRequest;
import com.luany.inventory.model.SolicitudRecuperacionPasswordRequest;
import com.luany.inventory.model.Usuario;
import com.luany.inventory.model.CodigoOtp;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.dao.DataAccessException;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:luanytest;DB_CLOSE_DELAY=-1;MODE=MySQL",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "BREVO_API_KEY=",
        "BREVO_SENDER_EMAIL=",
        "BREVO_SENDER_NAME=LUANY",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@AutoConfigureMockMvc
class InventoryApplicationTests {
    @Value("${server.servlet.session.timeout}")
    private Duration sessionTimeout;

    @Autowired
    private AuthService authService;

    @Autowired
    private RecuperacionPasswordService recuperacionPasswordService;

    @Autowired
    private UsuarioRepository usuarioRepository;

    @Autowired
    private RecuperacionPasswordTokenRepository tokenRepository;

    @Autowired
    private CodigoOtpRepository otpRepository;

    @MockitoSpyBean
    private CorreoService correoService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private MockMvc mockMvc;

    @MockitoSpyBean
    private SessionRegistry sessionRegistry;

    @Autowired
    private BloqueoIpService bloqueoIpService;

    @BeforeEach
    void limpiarUsuarios() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS registro_inicial (
                    id TINYINT NOT NULL PRIMARY KEY,
                    completado BOOLEAN NOT NULL DEFAULT FALSE,
                    CONSTRAINT chk_registro_inicial_id CHECK (id = 1)
                )
                """);
        otpRepository.deleteAll();
        tokenRepository.deleteAll();
        doNothing().when(correoService).enviarOtp(anyString(), anyString(), anyString());
        jdbcTemplate.execute("DELETE FROM intentos_seguridad");
        jdbcTemplate.execute("DELETE FROM bloqueos_ip");
        jdbcTemplate.execute("DELETE FROM bloqueos_historial");
        jdbcTemplate.execute("DELETE FROM auditoria_seguridad");
        usuarioRepository.deleteAll();
        jdbcTemplate.update("DELETE FROM registro_inicial");
        jdbcTemplate.update("INSERT INTO registro_inicial (id, completado) VALUES (1, FALSE)");
    }

    @Test
    void contextLoads() {
    }

    @Test
    void sesionTieneExpiracionDeTreintaMinutos() {
        assertEquals(Duration.ofMinutes(30), sessionTimeout);
    }

    @Test
    void loginSoloCreaSesionTrasOtpYConservaElRolEmpleado() throws Exception {
        String email = "empleado-otp@luany.com";
        String password = "ContrasenaAnterior2026!";
        Usuario usuario = usuarioActivo(email);
        usuario.setPassword(passwordEncoder.encode(password));
        usuario.setDebeCambiarPassword(false);
        usuario = usuarioRepository.saveAndFlush(usuario);

        mockMvc.perform(get("/dashboard.html"))
                .andExpect(status().isUnauthorized());
        var inicio = mockMvc.perform(post("/api/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"%s"}
                                """.formatted(email, password)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.correoEnmascarado").exists())
                .andExpect(jsonPath("$.codigo").doesNotExist())
                .andReturn();

        MockHttpSession sesionPendiente =
                (MockHttpSession) inicio.getRequest().getSession(false);
        assertNotNull(sesionPendiente);
        mockMvc.perform(get("/api/auth/otp/pendiente").session(sesionPendiente))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.correoEnmascarado").exists());
        mockMvc.perform(post("/api/auth/login")
                        .session(sesionPendiente)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"%s"}
                                """.formatted(email, password)))
                .andExpect(status().isTooManyRequests());
        mockMvc.perform(get("/api/auth/otp/pendiente").session(sesionPendiente))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/auth/me").session(sesionPendiente))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/dashboard.html").session(sesionPendiente))
                .andExpect(status().isUnauthorized());

        org.mockito.ArgumentCaptor<String> codigoCaptor =
                org.mockito.ArgumentCaptor.forClass(String.class);
        verify(correoService).enviarOtp(eq(email), anyString(), codigoCaptor.capture());
        String codigo = codigoCaptor.getValue();
        assertTrue(codigo.matches("\\d{6}"));
        var otpPersistido = otpRepository.findAll().get(0);
        assertNotEquals(codigo, otpPersistido.getCodigoHash());
        assertTrue(passwordEncoder.matches(codigo, otpPersistido.getCodigoHash()));

        var verificacion = mockMvc.perform(post("/api/auth/otp/verificar")
                        .session(sesionPendiente)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"codigo\":\"" + codigo + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rol").value("EMPLEADO"))
                .andExpect(jsonPath("$.debeCambiarPassword").value(false))
                .andReturn();
        MockHttpSession sesionAutenticada =
                (MockHttpSession) verificacion.getRequest().getSession(false);
        mockMvc.perform(get("/api/auth/me").session(sesionAutenticada))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.rol").value("EMPLEADO"));
        mockMvc.perform(get("/dashboard.html").session(sesionAutenticada))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/auth/otp/verificar")
                        .session(sesionAutenticada)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"codigo\":\"" + codigo + "\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void cincoErroresOtpSeGuardanYBloqueanLaVerificacion() throws Exception {
        String email = "intentos-otp@luany.com";
        Usuario usuario = usuarioActivo(email);
        usuario.setPassword(passwordEncoder.encode("ContrasenaAnterior2026!"));
        usuarioRepository.saveAndFlush(usuario);

        var inicio = mockMvc.perform(post("/api/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"ContrasenaAnterior2026!"}
                                """.formatted(email)))
                .andExpect(status().isOk())
                .andReturn();
        MockHttpSession sesion =
                (MockHttpSession) inicio.getRequest().getSession(false);
        org.mockito.ArgumentCaptor<String> codigoCaptor =
                org.mockito.ArgumentCaptor.forClass(String.class);
        verify(correoService).enviarOtp(eq(email), anyString(), codigoCaptor.capture());
        String codigoIncorrecto = "000000".equals(codigoCaptor.getValue()) ? "000001" : "000000";

        for (int intento = 0; intento < 5; intento++) {
            mockMvc.perform(post("/api/auth/otp/verificar")
                            .session(sesion)
                            .with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"codigo\":\"" + codigoIncorrecto + "\"}"))
                    .andExpect(status().isUnauthorized());
        }
        assertEquals(5, otpRepository.findAll().get(0).getIntentosFallidos());
        mockMvc.perform(post("/api/auth/otp/verificar")
                        .session(sesion)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"codigo\":\"" + codigoIncorrecto + "\"}"))
                .andExpect(status().isTooManyRequests());
        CodigoOtp codigoActual = otpRepository.findAll().get(0);
        jdbcTemplate.update("UPDATE codigos_otp SET creado_en = ? WHERE id = ?",
                LocalDateTime.now(ZoneId.of("America/Lima")).minusSeconds(61), codigoActual.getId());
        mockMvc.perform(post("/api/auth/otp/reenviar")
                        .session(sesion)
                        .with(csrf()))
                .andExpect(status().isTooManyRequests());
        mockMvc.perform(get("/api/auth/me").session(sesion))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void codigoOtpVencidoNoPermiteCompletarElInicioDeSesion() throws Exception {
        String email = "vencido-otp@luany.com";
        Usuario usuario = usuarioActivo(email);
        usuario.setPassword(passwordEncoder.encode("ContrasenaAnterior2026!"));
        usuarioRepository.saveAndFlush(usuario);

        var inicio = mockMvc.perform(post("/api/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"ContrasenaAnterior2026!"}
                                """.formatted(email)))
                .andExpect(status().isOk())
                .andReturn();
        MockHttpSession sesion =
                (MockHttpSession) inicio.getRequest().getSession(false);
        org.mockito.ArgumentCaptor<String> codigoCaptor =
                org.mockito.ArgumentCaptor.forClass(String.class);
        verify(correoService).enviarOtp(eq(email), anyString(), codigoCaptor.capture());
        jdbcTemplate.update("UPDATE codigos_otp SET expira_en = ?",
                LocalDateTime.now(ZoneId.of("America/Lima")).minusSeconds(1));

        mockMvc.perform(post("/api/auth/otp/verificar")
                        .session(sesion)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"codigo\":\"" + codigoCaptor.getValue() + "\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/auth/me").session(sesion))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void reenvioOtpEsRechazadoHastaCumplirSesentaSegundos() throws Exception {
        String email = "reenviar-otp@luany.com";
        Usuario usuario = usuarioActivo(email);
        usuario.setPassword(passwordEncoder.encode("ContrasenaAnterior2026!"));
        usuarioRepository.saveAndFlush(usuario);

        var inicio = mockMvc.perform(post("/api/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"ContrasenaAnterior2026!"}
                                """.formatted(email)))
                .andExpect(status().isOk())
                .andReturn();
        MockHttpSession sesion =
                (MockHttpSession) inicio.getRequest().getSession(false);
        org.mockito.ArgumentCaptor<String> codigoInicialCaptor =
                org.mockito.ArgumentCaptor.forClass(String.class);
        verify(correoService).enviarOtp(eq(email), anyString(), codigoInicialCaptor.capture());
        String codigoInicial = codigoInicialCaptor.getValue();

        mockMvc.perform(post("/api/auth/otp/reenviar")
                        .session(sesion)
                        .with(csrf()))
                .andExpect(status().isTooManyRequests());

        CodigoOtp otpInicial = otpRepository.findAll().get(0);
        jdbcTemplate.update("UPDATE codigos_otp SET creado_en = ? WHERE id = ?",
                LocalDateTime.now(ZoneId.of("America/Lima")).minusSeconds(61), otpInicial.getId());

        mockMvc.perform(post("/api/auth/otp/reenviar")
                        .session(sesion)
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.codigo").doesNotExist());
        assertNotNull(otpRepository.findById(otpInicial.getId()).orElseThrow().getUtilizadoEn());
        assertEquals(2, otpRepository.count());
        org.mockito.ArgumentCaptor<String> codigosCaptor =
                org.mockito.ArgumentCaptor.forClass(String.class);
        verify(correoService, times(2)).enviarOtp(eq(email), anyString(), codigosCaptor.capture());
        String codigoNuevo = codigosCaptor.getAllValues().get(1);
        assertNotEquals(codigoInicial, codigoNuevo);

        mockMvc.perform(post("/api/auth/otp/verificar")
                        .session(sesion)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"codigo\":\"" + codigoInicial + "\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/auth/otp/verificar")
                        .session(sesion)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"codigo\":\"" + codigoNuevo + "\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void falloDeBrevoAlReenviarConservaElCodigoVigenteYElCooldown() throws Exception {
        String email = "fallo-reenvio-otp@luany.com";
        Usuario usuario = usuarioActivo(email);
        usuario.setPassword(passwordEncoder.encode("ContrasenaAnterior2026!"));
        usuario.setDebeCambiarPassword(false);
        usuarioRepository.saveAndFlush(usuario);

        var inicio = mockMvc.perform(post("/api/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"ContrasenaAnterior2026!"}
                                """.formatted(email)))
                .andExpect(status().isOk())
                .andReturn();
        MockHttpSession sesion =
                (MockHttpSession) inicio.getRequest().getSession(false);
        org.mockito.ArgumentCaptor<String> codigoCaptor =
                org.mockito.ArgumentCaptor.forClass(String.class);
        verify(correoService).enviarOtp(eq(email), anyString(), codigoCaptor.capture());
        String codigoInicial = codigoCaptor.getValue();
        CodigoOtp otpInicial = otpRepository.findAll().get(0);
        jdbcTemplate.update("UPDATE codigos_otp SET creado_en = ? WHERE id = ?",
                LocalDateTime.now(ZoneId.of("America/Lima")).minusSeconds(61), otpInicial.getId());
        doThrow(new CorreoEnvioException()).when(correoService)
                .enviarOtp(eq(email), anyString(), anyString());

        mockMvc.perform(post("/api/auth/otp/reenviar")
                        .session(sesion)
                        .with(csrf()))
                .andExpect(status().isServiceUnavailable());

        CodigoOtp codigoPersistido = otpRepository.findById(otpInicial.getId()).orElseThrow();
        assertNull(codigoPersistido.getUtilizadoEn());
        assertEquals(2, otpRepository.count());
        mockMvc.perform(get("/api/auth/otp/pendiente").session(sesion))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reenvioEnSegundos")
                        .value(org.hamcrest.Matchers.greaterThan(0)));
        mockMvc.perform(post("/api/auth/otp/reenviar")
                        .session(sesion)
                        .with(csrf()))
                .andExpect(status().isTooManyRequests());

        mockMvc.perform(post("/api/auth/otp/verificar")
                        .session(sesion)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"codigo\":\"" + codigoInicial + "\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void cuentaConCambioObligatorioNoEntraAlDashboardHastaCompletarElCambio() throws Exception {
        String email = "password-obligatoria@luany.com";
        Usuario usuario = usuarioActivo(email);
        usuario.setPassword(passwordEncoder.encode("ContrasenaTemporal2026!"));
        usuario.setDebeCambiarPassword(true);
        usuarioRepository.saveAndFlush(usuario);

        MockHttpSession sesion = completarLogin(email, "ContrasenaTemporal2026!");
        mockMvc.perform(get("/cambiar-password.html").session(sesion))
                .andExpect(status().isOk());
        mockMvc.perform(get("/dashboard.html").session(sesion))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/auth/cambiar-password")
                        .session(sesion)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"nuevaPassword":"NuevaClaveSegura2026!",
                                 "confirmarPassword":"NuevaClaveSegura2026!"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.debeCambiarPassword").value(false));
        mockMvc.perform(get("/dashboard.html").session(sesion))
                .andExpect(status().isOk());
    }

    @Test
    void inicioDeSesionConOtpRespetaBloqueoPersistenteDeIp() throws Exception {
        String ip = "192.0.2.77";
        for (int intento = 0; intento < 5; intento++) {
            bloqueoIpService.registrarFallido(ip);
        }
        Usuario usuario = usuarioActivo("ip-bloqueada@luany.com");
        usuario.setPassword(passwordEncoder.encode("ContrasenaAnterior2026!"));
        usuarioRepository.saveAndFlush(usuario);

        mockMvc.perform(post("/api/auth/login")
                        .with(csrf())
                        .with(peticion -> {
                            peticion.setRemoteAddr(ip);
                            return peticion;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"ip-bloqueada@luany.com",
                                 "password":"ContrasenaAnterior2026!"}
                                """))
                .andExpect(status().isTooManyRequests());
        verify(correoService, never()).enviarOtp(anyString(), anyString(), anyString());
    }

    @Test
    void bloqueoManualRespondeConEstadoYDesbloqueoPermiteIniciarSesion() throws Exception {
        Usuario administrador = usuarioActivo("admin-bloqueo@luany.com");
        administrador.setRol("ADMIN");
        usuarioRepository.saveAndFlush(administrador);
        Usuario empleado = usuarioActivo("empleado-bloqueo@luany.com");
        empleado.setDebeCambiarPassword(false);
        empleado.setPassword(passwordEncoder.encode("ContrasenaAnterior2026!"));
        empleado = usuarioRepository.saveAndFlush(empleado);

        mockMvc.perform(post("/api/seguridad/usuarios/{id}/bloquear", empleado.getId())
                        .with(user(administrador.getEmail()).roles("ADMIN"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"motivo\":\"Revisión administrativa\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bloqueadoManual").value(true))
                .andExpect(jsonPath("$.deshabilitado").value(false));
        assertTrue(usuarioRepository.findById(empleado.getId()).orElseThrow().isBloqueadoManual());

        LoginRequest login = new LoginRequest();
        login.setEmail(empleado.getEmail());
        login.setPassword("ContrasenaAnterior2026!");
        assertThrows(ResponseStatusException.class,
                () -> authService.iniciarVerificacionOtp(login, "bloqueado-1", null));

        mockMvc.perform(post("/api/seguridad/usuarios/{id}/desbloquear", empleado.getId())
                        .with(user(administrador.getEmail()).roles("ADMIN"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"motivo\":\"Revisión concluida\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bloqueadoManual").value(false));
        assertFalse(usuarioRepository.findById(empleado.getId()).orElseThrow().isBloqueadoManual());

        assertEquals(empleado.getEmail(),
                authService.iniciarVerificacionOtp(login, "desbloqueado-1", null).getEmail());
    }

    @Test
    void empleadoNoPuedeUsarElEndpointDeBloqueoManual() throws Exception {
        mockMvc.perform(post("/api/seguridad/usuarios/1/bloquear")
                        .with(user("empleado@luany.com").roles("EMPLEADO"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"motivo\":\"Prueba\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void faltaDeApiKeyConservaLaCuentaYMarcaLaNotificacionComoFallidaDespuesDelCommit() {
        CrearEmpleadoRequest request = new CrearEmpleadoRequest();
        request.setNombre("Usuario guardado");
        request.setEmail("guardado@luany.com");

        var resultado = authService.crearEmpleado(request);

        assertTrue(resultado.notificacionRequerida());
        assertFalse(resultado.notificacionAceptada());
        assertEquals("guardado@luany.com", resultado.resultado().usuario().email());
        assertTrue(usuarioRepository.buscarPorEmail("guardado@luany.com").isPresent());
    }

    @Test
    void registroInicialCreaAdminConBCryptSinCambioObligatorioNiCorreo() {
        RegistroInicialRequest request = registroInicial("Admin", "admin@luany.com");

        var respuesta = authService.registrarPrimerAdministrador(request);

        Usuario guardado = usuarioRepository.buscarPorEmail("admin@luany.com").orElseThrow();
        assertEquals("ADMIN", guardado.getRol());
        assertFalse(guardado.isDebeCambiarPassword());
        assertTrue(passwordEncoder.matches(request.getPassword(), guardado.getPassword()));
        assertNotEquals(request.getPassword(), guardado.getPassword());
        assertEquals("ADMIN", respuesta.rol());
        assertFalse(respuesta.debeCambiarPassword());
        assertFalse(java.util.Arrays.stream(respuesta.getClass().getRecordComponents())
                .anyMatch(component -> component.getName().equals("password")));
        assertTrue(jdbcTemplate.queryForObject(
                "SELECT completado FROM registro_inicial WHERE id = 1", Boolean.class));
        assertFalse(authService.registroInicialDisponible());
    }

    @Test
    void segundoRegistroInicialEsRechazado() {
        authService.registrarPrimerAdministrador(registroInicial("Admin", "admin@luany.com"));

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> authService.registrarPrimerAdministrador(
                        registroInicial("Otro", "otro@luany.com")));

        assertEquals(org.springframework.http.HttpStatus.CONFLICT, error.getStatusCode());
        assertEquals(1, usuarioRepository.count());
        assertEquals(1, usuarioRepository.countByRol("ADMIN"));
    }

    @Test
    void contrasenasQueNoCoincidenRechazanElRegistro() {
        RegistroInicialRequest request = registroInicial("Admin", "admin@luany.com");
        request.setConfirmarPassword("OtraClaveSegura2026!");

        assertThrows(IllegalArgumentException.class,
                () -> authService.registrarPrimerAdministrador(request));
        assertFalse(jdbcTemplate.queryForObject(
                "SELECT completado FROM registro_inicial WHERE id = 1", Boolean.class));
        assertEquals(0, usuarioRepository.count());
    }

    @Test
    void indicadorSinInicializarImpideElRegistro() {
        jdbcTemplate.update("DELETE FROM registro_inicial");

        assertFalse(authService.registroInicialDisponible());
        assertThrows(ResponseStatusException.class,
                () -> authService.registrarPrimerAdministrador(
                        registroInicial("Admin", "admin@luany.com")));
        assertEquals(0, usuarioRepository.count());
    }

    @Test
    void tablaDeControlAusenteImpideElRegistroSinCrearUsuarios() {
        jdbcTemplate.execute("DROP TABLE registro_inicial");

        assertThrows(DataAccessException.class,
                () -> authService.registrarPrimerAdministrador(
                        registroInicial("Admin", "admin@luany.com")));
        assertEquals(0, usuarioRepository.count());
    }

    @Test
    void usuarioExistenteImpideRegistroAunqueElIndicadorEsteDisponible() {
        Usuario existente = new Usuario();
        existente.setNombre("Empleado");
        existente.setEmail("empleado@luany.com");
        existente.setNombreUsuario("empleado");
        existente.setPassword(passwordEncoder.encode("ClaveSegura2026!"));
        existente.setRol("EMPLEADO");
        usuarioRepository.saveAndFlush(existente);

        assertFalse(authService.registroInicialDisponible());
        assertThrows(ResponseStatusException.class,
                () -> authService.registrarPrimerAdministrador(
                        registroInicial("Admin", "admin@luany.com")));
        assertFalse(jdbcTemplate.queryForObject(
                "SELECT completado FROM registro_inicial WHERE id = 1", Boolean.class));
        assertEquals(1, usuarioRepository.count());
    }

    @Test
    void falloAlGuardarRevierteElIndicadorDeRegistro() {
        RegistroInicialRequest request = registroInicial("N".repeat(101), "admin@luany.com");

        assertThrows(RuntimeException.class,
                () -> authService.registrarPrimerAdministrador(request));

        assertFalse(jdbcTemplate.queryForObject(
                "SELECT completado FROM registro_inicial WHERE id = 1", Boolean.class));
        assertEquals(0, usuarioRepository.count());
    }

    @Test
    void registrosInicialesConcurrentesCreanUnSoloAdministradorEnH2() throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        var inicio = new CountDownLatch(1);
        var listo = new CountDownLatch(2);
        try {
            var primero = executor.submit(() -> intentarRegistroConcurrently(
                    registroInicial("Admin Uno", "admin1@luany.com"), inicio, listo));
            var segundo = executor.submit(() -> intentarRegistroConcurrently(
                    registroInicial("Admin Dos", "admin2@luany.com"), inicio, listo));

            assertTrue(listo.await(5, TimeUnit.SECONDS));
            inicio.countDown();

            int exitosos = (primero.get(10, TimeUnit.SECONDS) ? 1 : 0)
                    + (segundo.get(10, TimeUnit.SECONDS) ? 1 : 0);
            assertEquals(1, exitosos);
            assertEquals(1, usuarioRepository.count());
            assertEquals(1, usuarioRepository.countByRol("ADMIN"));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void fallaCorreoDeRecuperacionInvalidaElTokenGenerado() {
        Usuario usuario = usuarioActivo("recuperacion@luany.com");
        usuarioRepository.saveAndFlush(usuario);
        SolicitudRecuperacionPasswordRequest request = new SolicitudRecuperacionPasswordRequest();
        request.setEmail(usuario.getEmail());

        assertEquals("Si existe una cuenta activa asociada a ese correo, recibirás instrucciones "
                        + "para restablecer tu contraseña.",
                recuperacionPasswordService.solicitarRecuperacion(request));
        assertEquals(1, tokenRepository.count());
        assertNotNull(tokenRepository.findAll().get(0).getUtilizadoEn());
        assertTrue(tokenRepository.findByTokenHashAndUtilizadoEnIsNull(
                tokenRepository.findAll().get(0).getTokenHash()).isEmpty());
    }

    @Test
    void respuestaHttpNoRevelaSiExisteUnaCuentaEnLaRecuperacion() throws Exception {
        String cuerpo = """
                {"email":"desconocido@luany.com"}
                """;
        var correoInexistente = mockMvc.perform(post("/api/auth/solicitar-recuperacion")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cuerpo))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mensaje").value(
                        "Si existe una cuenta activa asociada a ese correo, recibirás instrucciones "
                                + "para restablecer tu contraseña."))
                .andExpect(jsonPath("$.token").doesNotExist())
                .andReturn()
                .getResponse()
                .getContentAsString();

        usuarioRepository.saveAndFlush(usuarioActivo("recuperacion@luany.com"));
        var correoRegistradoConFalloProveedor = mockMvc.perform(post("/api/auth/solicitar-recuperacion")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"recuperacion@luany.com"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mensaje")
                        .value("Si existe una cuenta activa asociada a ese correo, recibirás instrucciones "
                                + "para restablecer tu contraseña."))
                .andExpect(jsonPath("$.token").doesNotExist())
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertEquals(correoInexistente, correoRegistradoConFalloProveedor);
        assertEquals(1, tokenRepository.count());
        assertNotNull(tokenRepository.findAll().get(0).getUtilizadoEn());
    }

    @Test
    void restablecimientoGuardaBCryptYConsumeTokenEnH2() throws Exception {
        String tokenPlano = "token-valido-para-prueba-de-integracion";
        Usuario usuario = usuarioRepository.saveAndFlush(usuarioActivo("reset@luany.com"));
        usuario.setPassword(passwordEncoder.encode("ContrasenaAnterior2026!"));
        usuario.setDebeCambiarPassword(true);
        usuarioRepository.saveAndFlush(usuario);
        CodigoOtp otpPendiente = guardarOtpPendiente(usuario, "reset-password");
        guardarToken(tokenPlano, usuario, LocalDateTime.now(ZoneOffset.UTC).plusMinutes(10), null);

        String mensaje = recuperacionPasswordService.restablecerPassword(
                restablecer(tokenPlano, "NuevaClaveSegura2026!"));

        Usuario actualizado = usuarioRepository.buscarPorEmail("reset@luany.com").orElseThrow();
        assertTrue(mensaje.contains("actualizó correctamente"));
        assertTrue(passwordEncoder.matches("NuevaClaveSegura2026!", actualizado.getPassword()));
        assertNotEquals("NuevaClaveSegura2026!", actualizado.getPassword());
        assertFalse(actualizado.isDebeCambiarPassword());
        assertNotNull(tokenRepository.findAll().get(0).getUtilizadoEn());
        assertNotNull(otpRepository.findById(otpPendiente.getId()).orElseThrow().getUtilizadoEn());
        assertThrows(ResponseStatusException.class,
                () -> recuperacionPasswordService.restablecerPassword(
                        restablecer(tokenPlano, "OtraClaveSegura2026!")));
    }

    @Test
    void restablecerPasswordExpiraSesionYBloqueaSuAccesoProtegido() throws Exception {
        String email = "sesion-revocada@luany.com";
        String passwordActual = "ContrasenaAnterior2026!";
        String tokenPlano = "token-para-revocar-sesion-integracion";
        Usuario usuario = usuarioActivo(email);
        usuario.setPassword(passwordEncoder.encode(passwordActual));
        usuario.setDebeCambiarPassword(false);
        usuario = usuarioRepository.saveAndFlush(usuario);
        guardarToken(tokenPlano, usuario, LocalDateTime.now(ZoneOffset.UTC).plusMinutes(10), null);

        MockHttpSession sesionAnterior = completarLogin(email, passwordActual);

        mockMvc.perform(get("/api/auth/me").session(sesionAnterior))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email));
        assertNotNull(sessionRegistry.getSessionInformation(sesionAnterior.getId()));

        mockMvc.perform(post("/api/auth/restablecer-password")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"token":"%s","nuevaPassword":"NuevaClaveSegura2026!",
                                 "confirmarPassword":"NuevaClaveSegura2026!"}
                                """.formatted(tokenPlano)))
                .andExpect(status().isOk());

        var informacionSesion = sessionRegistry.getSessionInformation(sesionAnterior.getId());
        assertNotNull(informacionSesion);
        assertTrue(informacionSesion.isExpired());

        mockMvc.perform(get("/api/auth/me").session(sesionAnterior))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.mensaje")
                        .value("Tu sesión ha expirado. Inicia sesión nuevamente."))
                .andExpect(result -> assertNull(result.getHandler()));
    }

    @Test
    void usuarioAutenticadoActualizaPasswordConservaSesionYPuedeCerrarSesion() throws Exception {
        String email = "actualizacion-password@luany.com";
        String passwordActual = "ContrasenaActual2026!";
        String nuevaPassword = "NuevaClaveSegura2026!";
        Usuario usuario = usuarioActivo(email);
        usuario.setPassword(passwordEncoder.encode(passwordActual));
        usuario.setDebeCambiarPassword(false);
        usuario = usuarioRepository.saveAndFlush(usuario);

        MockHttpSession sesion = completarLogin(email, passwordActual);
        assertNotNull(sesion);
        CodigoOtp otpPendiente = guardarOtpPendiente(usuario, "change-password");

        mockMvc.perform(post("/api/auth/cambiar-password")
                        .session(sesion)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"passwordActual":"%s","nuevaPassword":"%s",
                                 "confirmarPassword":"%s"}
                                """.formatted(passwordActual, nuevaPassword, nuevaPassword)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.debeCambiarPassword").value(false));

        Usuario actualizado = usuarioRepository.buscarPorEmail(email).orElseThrow();
        assertTrue(passwordEncoder.matches(nuevaPassword, actualizado.getPassword()));
        assertNotEquals(nuevaPassword, actualizado.getPassword());
        assertNotNull(otpRepository.findById(otpPendiente.getId()).orElseThrow().getUtilizadoEn());
        mockMvc.perform(get("/api/auth/me").session(sesion))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email));

        mockMvc.perform(post("/api/auth/logout")
                        .session(sesion)
                        .with(csrf()))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rechazaTokensExpiradosYUtilizadosEnH2() throws Exception {
        Usuario usuario = usuarioRepository.saveAndFlush(usuarioActivo("reset@luany.com"));
        String expirado = "token-expirado-integracion";
        String utilizado = "token-utilizado-integracion";
        guardarToken(expirado, usuario, LocalDateTime.now(ZoneOffset.UTC).minusSeconds(1), null);
        guardarToken(utilizado, usuario, LocalDateTime.now(ZoneOffset.UTC).plusMinutes(10),
                LocalDateTime.now(ZoneOffset.UTC).minusSeconds(1));

        assertThrows(ResponseStatusException.class,
                () -> recuperacionPasswordService.restablecerPassword(
                        restablecer(expirado, "NuevaClaveSegura2026!")));
        assertThrows(ResponseStatusException.class,
                () -> recuperacionPasswordService.restablecerPassword(
                        restablecer(utilizado, "NuevaClaveSegura2026!")));
        assertEquals(1, usuarioRepository.count());
    }

    @Test
    void dosRestablecimientosConcurrentesSoloConsumenUnaVezEnH2() throws Exception {
        String tokenPlano = "token-concurrente-integracion";
        Usuario usuario = usuarioRepository.saveAndFlush(usuarioActivo("concurrente@luany.com"));
        guardarToken(tokenPlano, usuario, LocalDateTime.now(ZoneOffset.UTC).plusMinutes(10), null);
        var executor = Executors.newFixedThreadPool(2);
        var inicio = new CountDownLatch(1);
        var listo = new CountDownLatch(2);
        try {
            var primero = executor.submit(() ->
                    intentarRestablecimientoConcurrente(tokenPlano, inicio, listo));
            var segundo = executor.submit(() ->
                    intentarRestablecimientoConcurrente(tokenPlano, inicio, listo));
            assertTrue(listo.await(5, TimeUnit.SECONDS));
            inicio.countDown();

            int exitosos = (primero.get(10, TimeUnit.SECONDS) ? 1 : 0)
                    + (segundo.get(10, TimeUnit.SECONDS) ? 1 : 0);
            assertEquals(1, exitosos);
            Usuario actualizado = usuarioRepository.buscarPorEmail("concurrente@luany.com").orElseThrow();
            assertTrue(passwordEncoder.matches("NuevaClaveSegura2026!", actualizado.getPassword()));
            assertNotNull(tokenRepository.findAll().get(0).getUtilizadoEn());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void cambioPasswordEsperaGeneracionOtpYDespuesInvalidaElCodigo() throws Exception {
        String email = "cambio-con-otp-concurrente@luany.com";
        String passwordActual = "ContrasenaAnterior2026!";
        Usuario usuario = usuarioActivo(email);
        usuario.setPassword(passwordEncoder.encode(passwordActual));
        usuario.setDebeCambiarPassword(false);
        usuarioRepository.saveAndFlush(usuario);

        afirmarMutacionEsperaGeneracionOtp(email, passwordActual,
                () -> authService.cambiarPassword(
                        email, cambioPassword(passwordActual, "NuevaClaveSegura2026!"), null));
    }

    @Test
    void restablecimientoEsperaGeneracionOtpYDespuesInvalidaElCodigo() throws Exception {
        String email = "reset-con-otp-concurrente@luany.com";
        String passwordActual = "ContrasenaAnterior2026!";
        String token = "token-reset-con-otp-concurrente";
        Usuario usuario = usuarioActivo(email);
        usuario.setPassword(passwordEncoder.encode(passwordActual));
        usuario.setDebeCambiarPassword(false);
        usuario = usuarioRepository.saveAndFlush(usuario);
        guardarToken(token, usuario, LocalDateTime.now(ZoneOffset.UTC).plusMinutes(10), null);

        afirmarMutacionEsperaGeneracionOtp(email, passwordActual,
                () -> recuperacionPasswordService.restablecerPassword(
                        restablecer(token, "NuevaClaveSegura2026!")));
    }

    @Test
    void cambioPasswordEsperaVerificacionOtpYExpiraLaSesionCreada() throws Exception {
        String email = "cambio-durante-verificacion-otp@luany.com";
        String passwordActual = "ContrasenaAnterior2026!";
        Usuario usuario = usuarioActivo(email);
        usuario.setPassword(passwordEncoder.encode(passwordActual));
        usuario.setDebeCambiarPassword(false);
        usuarioRepository.saveAndFlush(usuario);

        afirmarMutacionEsperaRegistroDeSesion(email, passwordActual,
                () -> authService.cambiarPassword(
                        email, cambioPassword(passwordActual, "NuevaClaveSegura2026!"), null));
    }

    @Test
    void restablecimientoEsperaVerificacionOtpYExpiraLaSesionCreada() throws Exception {
        String email = "reset-durante-verificacion-otp@luany.com";
        String passwordActual = "ContrasenaAnterior2026!";
        String token = "token-reset-durante-verificacion-otp";
        Usuario usuario = usuarioActivo(email);
        usuario.setPassword(passwordEncoder.encode(passwordActual));
        usuario.setDebeCambiarPassword(false);
        usuario = usuarioRepository.saveAndFlush(usuario);
        guardarToken(token, usuario, LocalDateTime.now(ZoneOffset.UTC).plusMinutes(10), null);

        afirmarMutacionEsperaRegistroDeSesion(email, passwordActual,
                () -> recuperacionPasswordService.restablecerPassword(
                        restablecer(token, "NuevaClaveSegura2026!")));
    }

    @Test
    void otpInvalidadoPorRestablecimientoNoPuedeCrearSesion() throws Exception {
        String email = "otp-invalidado-no-sesion@luany.com";
        String password = "ContrasenaAnterior2026!";
        String token = "token-otp-invalidado-no-sesion";
        Usuario usuario = usuarioActivo(email);
        usuario.setPassword(passwordEncoder.encode(password));
        usuario.setDebeCambiarPassword(false);
        usuario = usuarioRepository.saveAndFlush(usuario);
        guardarToken(token, usuario, LocalDateTime.now(ZoneOffset.UTC).plusMinutes(10), null);
        PendingLogin login = iniciarLoginPendiente(email, password);

        recuperacionPasswordService.restablecerPassword(
                restablecer(token, "NuevaClaveSegura2026!"));

        mockMvc.perform(post("/api/auth/otp/verificar")
                        .session(login.sesion())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"codigo\":\"" + login.codigo() + "\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/auth/me").session(login.sesion()))
                .andExpect(status().isUnauthorized());
        assertTrue(sessionRegistry.getAllSessions(email, false).isEmpty());
    }

    @Test
    void errorAlRegistrarSesionRevierteConsumoOtpYLimpiaSesion() throws Exception {
        String email = "error-registro-sesion-otp@luany.com";
        String password = "ContrasenaAnterior2026!";
        Usuario usuario = usuarioActivo(email);
        usuario.setPassword(passwordEncoder.encode(password));
        usuario.setDebeCambiarPassword(false);
        usuarioRepository.saveAndFlush(usuario);
        PendingLogin login = iniciarLoginPendiente(email, password);
        doAnswer(invocacion -> {
            invocacion.callRealMethod();
            throw new IllegalStateException("Fallo de prueba al registrar la sesión");
        }).when(sessionRegistry).registerNewSession(anyString(), any());

        var executor = Executors.newSingleThreadExecutor();
        try {
            var verificacion = executor.submit(() -> mockMvc.perform(post("/api/auth/otp/verificar")
                            .session(login.sesion())
                            .with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"codigo\":\"" + login.codigo() + "\"}"))
                    .andReturn());
            var respuesta = verificacion.get(10, TimeUnit.SECONDS);
            assertTrue(respuesta.getResponse().getStatus() >= 500);

            CodigoOtp otp = otpRepository.findAll().get(0);
            assertNull(otp.getUtilizadoEn());
            assertTrue(sessionRegistry.getAllSessions(email, false).isEmpty());
            mockMvc.perform(get("/api/auth/me").session(login.sesion()))
                    .andExpect(status().isUnauthorized());
        } finally {
            executor.shutdownNow();
        }
    }

    private void afirmarMutacionEsperaGeneracionOtp(
            String email, String passwordActual, Callable<?> mutacion) throws Exception {
        var codigoEnviado = new CountDownLatch(1);
        var continuarEnvio = new CountDownLatch(1);
        doAnswer(invocacion -> {
            codigoEnviado.countDown();
            if (!continuarEnvio.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Tiempo de espera agotado al liberar el envío OTP");
            }
            return null;
        }).when(correoService).enviarOtp(eq(email), anyString(), anyString());

        var executor = Executors.newFixedThreadPool(2);
        try {
            var inicio = executor.submit(() -> authService.iniciarVerificacionOtp(
                    loginRequest(email, passwordActual), "flujo-concurrente", "192.0.2.10"));
            assertTrue(codigoEnviado.await(10, TimeUnit.SECONDS));

            var mutacionIniciada = new CountDownLatch(1);
            var cambio = executor.submit(() -> {
                mutacionIniciada.countDown();
                return mutacion.call();
            });
            assertTrue(mutacionIniciada.await(5, TimeUnit.SECONDS));
            assertThrows(java.util.concurrent.TimeoutException.class,
                    () -> cambio.get(250, TimeUnit.MILLISECONDS),
                    "La mutación debe esperar el bloqueo de usuario retenido por la generación OTP");

            continuarEnvio.countDown();
            inicio.get(10, TimeUnit.SECONDS);
            cambio.get(10, TimeUnit.SECONDS);

            CodigoOtp otp = otpRepository.findAll().get(0);
            assertNotNull(otp.getUtilizadoEn(), "El cambio debe invalidar el OTP generado antes");
            assertThrows(ResponseStatusException.class, () -> authService.iniciarVerificacionOtp(
                    loginRequest(email, passwordActual), "flujo-antiguo", "192.0.2.10"));
        } finally {
            continuarEnvio.countDown();
            executor.shutdownNow();
        }
    }

    private void afirmarMutacionEsperaRegistroDeSesion(
            String email, String password, Callable<?> mutacion) throws Exception {
        PendingLogin login = iniciarLoginPendiente(email, password);
        var sesionRegistrada = new CountDownLatch(1);
        var continuarRegistro = new CountDownLatch(1);
        doAnswer(invocacion -> {
            Object resultado = invocacion.callRealMethod();
            sesionRegistrada.countDown();
            if (!continuarRegistro.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Tiempo de espera agotado al liberar el registro de sesión");
            }
            return resultado;
        }).when(sessionRegistry).registerNewSession(anyString(), any());

        var executor = Executors.newFixedThreadPool(2);
        try {
            var verificacion = executor.submit(() -> mockMvc.perform(post("/api/auth/otp/verificar")
                            .session(login.sesion())
                            .with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"codigo\":\"" + login.codigo() + "\"}"))
                    .andReturn());
            assertTrue(sesionRegistrada.await(10, TimeUnit.SECONDS),
                    "La solicitud debe verificar el OTP y registrar la sesión antes del commit");

            var mutacionIniciada = new CountDownLatch(1);
            var cambio = executor.submit(() -> {
                mutacionIniciada.countDown();
                return mutacion.call();
            });
            assertTrue(mutacionIniciada.await(5, TimeUnit.SECONDS));
            assertThrows(java.util.concurrent.TimeoutException.class,
                    () -> cambio.get(250, TimeUnit.MILLISECONDS),
                    "La mutación debe esperar el bloqueo retenido hasta el registro de sesión");

            continuarRegistro.countDown();
            var respuesta = verificacion.get(10, TimeUnit.SECONDS);
            assertEquals(200, respuesta.getResponse().getStatus());
            cambio.get(10, TimeUnit.SECONDS);

            String sessionId = respuesta.getRequest().getSession(false).getId();
            var informacionSesion = sessionRegistry.getSessionInformation(sessionId);
            assertNotNull(informacionSesion);
            assertTrue(informacionSesion.isExpired(),
                    "La mutación posterior debe identificar y expirar la sesión recién creada");
            assertNotNull(otpRepository.findAll().get(0).getUtilizadoEn());
        } finally {
            continuarRegistro.countDown();
            executor.shutdownNow();
        }
    }

    private PendingLogin iniciarLoginPendiente(String email, String password) throws Exception {
        var inicio = mockMvc.perform(post("/api/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"%s"}
                                """.formatted(email, password)))
                .andExpect(status().isOk())
                .andReturn();
        org.mockito.ArgumentCaptor<String> codigoCaptor =
                org.mockito.ArgumentCaptor.forClass(String.class);
        verify(correoService).enviarOtp(eq(email), anyString(), codigoCaptor.capture());
        return new PendingLogin(
                (MockHttpSession) inicio.getRequest().getSession(false),
                codigoCaptor.getValue());
    }

    private LoginRequest loginRequest(String email, String password) {
        LoginRequest request = new LoginRequest();
        request.setEmail(email);
        request.setPassword(password);
        return request;
    }

    private CambioPasswordRequest cambioPassword(String actual, String nueva) {
        CambioPasswordRequest request = new CambioPasswordRequest();
        request.setPasswordActual(actual);
        request.setNuevaPassword(nueva);
        request.setConfirmarPassword(nueva);
        return request;
    }

    private record PendingLogin(MockHttpSession sesion, String codigo) {
    }

    private boolean intentarRegistroConcurrently(
            RegistroInicialRequest request, CountDownLatch inicio, CountDownLatch listo) throws Exception {
        listo.countDown();
        inicio.await();
        try {
            authService.registrarPrimerAdministrador(request);
            return true;
        } catch (ResponseStatusException error) {
            if (error.getStatusCode() == org.springframework.http.HttpStatus.CONFLICT) {
                return false;
            }
            throw error;
        }
    }

    private RegistroInicialRequest registroInicial(String nombre, String email) {
        RegistroInicialRequest request = new RegistroInicialRequest();
        request.setNombre(nombre);
        request.setEmail(email);
        request.setPassword("ClaveSegura2026!");
        request.setConfirmarPassword("ClaveSegura2026!");
        return request;
    }

    private boolean intentarRestablecimientoConcurrente(
            String token, CountDownLatch inicio, CountDownLatch listo) throws Exception {
        listo.countDown();
        inicio.await();
        try {
            recuperacionPasswordService.restablecerPassword(
                    restablecer(token, "NuevaClaveSegura2026!"));
            return true;
        } catch (ResponseStatusException error) {
            if (error.getStatusCode() == org.springframework.http.HttpStatus.BAD_REQUEST) {
                return false;
            }
            throw error;
        }
    }

    private Usuario usuarioActivo(String email) {
        Usuario usuario = new Usuario();
        usuario.setNombre("Usuario de prueba");
        usuario.setEmail(email);
        usuario.setNombreUsuario("usuario." + email.substring(0, email.indexOf('@')));
        usuario.setPassword(passwordEncoder.encode("ContrasenaAnterior2026!"));
        usuario.setRol("EMPLEADO");
        usuario.setEstado("ACTIVO");
        usuario.setDebeCambiarPassword(true);
        return usuario;
    }

    private void guardarToken(
            String tokenPlano, Usuario usuario, LocalDateTime expiraEn, LocalDateTime utilizadoEn)
            throws Exception {
        RecuperacionPasswordToken token = new RecuperacionPasswordToken();
        token.setUsuario(usuario);
        token.setTokenHash(hashToken(tokenPlano));
        token.setCreadoEn(LocalDateTime.now(ZoneOffset.UTC));
        token.setExpiraEn(expiraEn);
        token.setUtilizadoEn(utilizadoEn);
        tokenRepository.saveAndFlush(token);
    }

    private CodigoOtp guardarOtpPendiente(Usuario usuario, String flujo) {
        LocalDateTime creadoEn = LocalDateTime.now(ZoneOffset.UTC);
        CodigoOtp otp = new CodigoOtp();
        otp.setUsuario(usuario);
        otp.setAuthFlujoId(flujo);
        otp.setCodigoHash(passwordEncoder.encode("123456"));
        otp.setCreadoEn(creadoEn);
        otp.setExpiraEn(creadoEn.plusMinutes(5));
        otp.setIpSolicitud("192.0.2.1");
        return otpRepository.saveAndFlush(otp);
    }

    private MockHttpSession completarLogin(String email, String password) throws Exception {
        var inicio = mockMvc.perform(post("/api/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"%s"}
                                """.formatted(email, password)))
                .andExpect(status().isOk())
                .andReturn();
        MockHttpSession sesionPendiente =
                (MockHttpSession) inicio.getRequest().getSession(false);
        org.mockito.ArgumentCaptor<String> codigoCaptor =
                org.mockito.ArgumentCaptor.forClass(String.class);
        verify(correoService, atLeastOnce())
                .enviarOtp(eq(email), anyString(), codigoCaptor.capture());
        var verificacion = mockMvc.perform(post("/api/auth/otp/verificar")
                        .session(sesionPendiente)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"codigo\":\"" + codigoCaptor.getValue() + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return (MockHttpSession) verificacion.getRequest().getSession(false);
    }

    private RestablecerPasswordRequest restablecer(String token, String password) {
        RestablecerPasswordRequest request = new RestablecerPasswordRequest();
        request.setToken(token);
        request.setNuevaPassword(password);
        request.setConfirmarPassword(password);
        return request;
    }

    private String hashToken(String token) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(token.getBytes(StandardCharsets.UTF_8)));
    }

}