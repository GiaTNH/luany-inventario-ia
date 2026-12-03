package com.luany.inventory.controller;

import com.luany.inventory.model.UsuarioCreadoResponse;
import com.luany.inventory.model.CambiarRolRequest;
import com.luany.inventory.model.ActualizarUsuarioRequest;
import com.luany.inventory.model.UsuarioGestionResponse;
import com.luany.inventory.model.ResultadoNotificacion;
import com.luany.inventory.model.RegistroInicialRequest;
import com.luany.inventory.model.UsuarioResponse;
import com.luany.inventory.model.Usuario;
import com.luany.inventory.model.Producto;
import com.luany.inventory.service.ProductoService;
import com.luany.inventory.service.AuthService;
import com.luany.inventory.service.CorreoEnvioException;
import com.luany.inventory.service.CorreoService;
import com.luany.inventory.service.OtpService;
import com.luany.inventory.service.RecuperacionPasswordService;
import com.luany.inventory.service.SeguridadService;
import com.luany.inventory.service.UsuarioGestionService;
import com.luany.inventory.repository.UsuarioRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.server.ResponseStatusException;
import org.mockito.ArgumentCaptor;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = {AuthController.class, UsuarioController.class, ProductoController.class})
@Import({ConfiguracionSeguridad.class, ManejadorErrores.class})
@TestPropertySource(properties = "security.cors.allowed-origins=")
class UsuarioControllerSecurityTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private SessionRegistry sessionRegistry;

    @Autowired
    private CorsConfigurationSource corsConfigurationSource;

    @MockitoBean
    private AuthService authService;

    @MockitoBean
    private OtpService otpService;

    @MockitoBean
    private CorreoService correoService;

    @MockitoBean
    private UsuarioRepository usuarioRepository;

    @MockitoBean
    private RecuperacionPasswordService recuperacionPasswordService;

    @MockitoBean
    private ProductoService productoService;

    @MockitoBean
    private UsuarioGestionService usuarioGestionService;

    @MockitoBean
    private SeguridadService seguridadService;

    @Test
    void accesoDenegadoSeAuditaUnaVezYConservaEl403() throws Exception {
        mockMvc.perform(get("/api/usuarios")
                        .with(user("empleado").roles("EMPLEADO")))
                .andExpect(status().isForbidden());

        verify(seguridadService, times(1)).registrarAuditoria(
                eq("empleado"),
                eq("ACCESO_SIN_AUTORIZACION"),
                eq("DENEGADO"),
                any(),
                eq("Acceso denegado a ruta administrativa o restringida"));
    }

    @Test
    void corsNoPermiteOrigenesLocalesArbitrariosPorDefecto() {
        MockHttpServletRequest request =
                new MockHttpServletRequest("GET", "/api/auth/me");
        var cors = corsConfigurationSource.getCorsConfiguration(request);

        org.junit.jupiter.api.Assertions.assertNotNull(cors);
        org.junit.jupiter.api.Assertions.assertNull(cors.checkOrigin("http://localhost:3000"));
    }

    @Test
    void loginDesdeSesionAutenticadaDebeCerrarLaSesionAntesDeIniciarOtroReto() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .with(user("admin@luany.com").roles("ADMIN"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"otra@luany.com\",\"password\":\"secreta\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value(
                        "Cierra la sesión actual antes de iniciar otro proceso."));

        verify(authService, never()).iniciarVerificacionOtp(any(), anyString(), anyString());
        verifyNoInteractions(otpService, correoService);
    }

    @Test
    void endpointCsrfEntregaTokenDeSesionAceptadoPorElLogin() throws Exception {
        MvcResult resultado = mockMvc.perform(get("/api/auth/csrf"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.headerName").value("X-CSRF-TOKEN"))
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn();

        String cuerpoCsrf = resultado.getResponse().getContentAsString();
        String header = extraer(cuerpoCsrf, "headerName");
        String token = extraer(cuerpoCsrf, "token");
        MockHttpSession session = (MockHttpSession) resultado.getRequest().getSession(false);
        prepararInicioSesionOtp("ADMIN", false);

        MvcResult inicio = mockMvc.perform(post("/api/auth/login")
                        .session(session)
                        .header(header, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"prueba@luany.com\",\"password\":\"secreta\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.correoEnmascarado").exists())
                .andExpect(jsonPath("$.codigo").doesNotExist())
                .andReturn();
        MockHttpSession sesionPendiente =
                (MockHttpSession) inicio.getRequest().getSession(false);
        MvcResult verificacion = mockMvc.perform(post("/api/auth/otp/verificar")
                        .session(sesionPendiente)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"codigo\":\"123456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.debeCambiarPassword").value(false))
                .andReturn();
        org.junit.jupiter.api.Assertions.assertNotNull(
                sessionRegistry.getSessionInformation(
                        verificacion.getRequest().getSession(false).getId()));
    }

    @Test
    void estadoDeRegistroInicialEsPublico() throws Exception {
        when(authService.registroInicialDisponible()).thenReturn(true);

        mockMvc.perform(get("/api/auth/registro-inicial/disponible"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.disponible").value(true));

        verify(authService).registroInicialDisponible();
    }

    @Test
    void endpointsOtpNoPermitenVerificarNiReenviarSinRetoEnSesion() throws Exception {
        mockMvc.perform(post("/api/auth/otp/verificar")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"codigo\":\"123456\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/auth/otp/reenviar")
                        .with(csrf()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/auth/otp/pendiente"))
                .andExpect(status().isNoContent());

        verifyNoInteractions(otpService, correoService, usuarioRepository);
    }

    @Test
    void perfilPermiteActualizarNombreSinExponerRolEditable() throws Exception {
        when(authService.actualizarPerfil(eq("admin@luany.com"), any()))
                .thenReturn(usuario("ADMIN", false));

        mockMvc.perform(put("/api/auth/me/perfil")
                        .with(user("admin@luany.com").roles("ADMIN"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\":\"Usuario actualizado\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rol").value("ADMIN"))
                .andExpect(jsonPath("$.password").doesNotExist());

        verify(authService).actualizarPerfil(eq("admin@luany.com"), any());
    }

    @Test
    void perfilBloqueaUsuariosConCambioDePasswordPendiente() throws Exception {
        mockMvc.perform(put("/api/auth/me/perfil")
                        .with(user("temporal").authorities(
                                new SimpleGrantedAuthority("PASSWORD_CHANGE_REQUIRED")))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\":\"No permitido\"}"))
                .andExpect(status().isForbidden());

        verify(authService, never()).actualizarPerfil(any(), any());
    }

    @Test
    void solicitudesDeRecuperacionSonPublicasPeroRequierenCsrf() throws Exception {
        when(recuperacionPasswordService.solicitarRecuperacion(any(), any()))
                .thenReturn("Si existe una cuenta activa asociada a ese correo, recibirás instrucciones "
                        + "para restablecer tu contraseña.");
        when(recuperacionPasswordService.restablecerPassword(any()))
                .thenReturn("Tu contraseña se actualizó correctamente. Ya puedes iniciar sesión.");

        mockMvc.perform(post("/api/auth/solicitar-recuperacion")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"ana@luany.com\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(recuperacionPasswordService);

        mockMvc.perform(post("/api/auth/solicitar-recuperacion")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"ana@luany.com\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mensaje").value(
                        "Si existe una cuenta activa asociada a ese correo, recibirás instrucciones "
                                + "para restablecer tu contraseña."))
                .andExpect(jsonPath("$.token").doesNotExist());

        mockMvc.perform(post("/api/auth/restablecer-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"token":"token-secreto","nuevaPassword":"NuevaClaveSegura2026!",
                                 "confirmarPassword":"NuevaClaveSegura2026!"}
                                """))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/auth/restablecer-password")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"token":"token-secreto","nuevaPassword":"NuevaClaveSegura2026!",
                                 "confirmarPassword":"NuevaClaveSegura2026!"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mensaje").exists())
                .andExpect(jsonPath("$.token").doesNotExist());

        verify(recuperacionPasswordService).solicitarRecuperacion(any(), any());
        verify(recuperacionPasswordService).restablecerPassword(any());
    }

    @Test
    void registroInicialEsPublicoPeroRequiereCsrfYNoAceptaRolDelCliente() throws Exception {
        when(authService.registrarPrimerAdministrador(any())).thenReturn(
                new UsuarioResponse(1L, "Admin", "admin@luany.com", "ADMIN", false));

        mockMvc.perform(post("/api/auth/registro-inicial")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"nombre":"Admin","email":"admin@luany.com",
                                 "password":"ClaveSegura2026!","confirmarPassword":"ClaveSegura2026!",
                                 "rol":"EMPLEADO"}
                                """))
                .andExpect(status().isForbidden());

        verify(authService, never()).registrarPrimerAdministrador(any());

        mockMvc.perform(post("/api/auth/registro-inicial")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"nombre":"Admin","email":"admin@luany.com",
                                 "password":"ClaveSegura2026!","confirmarPassword":"ClaveSegura2026!",
                                 "rol":"EMPLEADO"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.rol").value("ADMIN"))
                .andExpect(jsonPath("$.debeCambiarPassword").value(false))
                .andExpect(jsonPath("$.password").doesNotExist());

        ArgumentCaptor<RegistroInicialRequest> requestCaptor =
                ArgumentCaptor.forClass(RegistroInicialRequest.class);
        verify(authService).registrarPrimerAdministrador(requestCaptor.capture());
        assertEquals("admin@luany.com", requestCaptor.getValue().getEmail());
    }

    @Test
    void usuarioAnonimoNoPuedeCrearEmpleado() throws Exception {
        mockMvc.perform(post("/api/usuarios")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\":\"Ana\",\"email\":\"ana@luany.com\"}"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(authService);
    }

    @Test
    void usuarioAnonimoNoPuedeAccederALasApiDeInventario() throws Exception {
        mockMvc.perform(get("/api/productos"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(productoService);
    }

    @Test
    void empleadoAutenticadoPuedeConsultarApiDeInventario() throws Exception {
        MockHttpSession session = iniciarSesion("EMPLEADO");
        when(productoService.listar()).thenReturn(java.util.List.of());

        mockMvc.perform(get("/api/productos").session(session))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));

        verify(productoService).listar();
    }

    @Test
    void administradorAutenticadoPuedeConsultarApiDeInventario() throws Exception {
        MockHttpSession session = iniciarSesion("ADMIN");
        when(productoService.listar()).thenReturn(java.util.List.of());

        mockMvc.perform(get("/api/productos").session(session))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));

        verify(productoService).listar();
    }

    @Test
    void empleadoAutenticadoNoPuedeCrearOtroUsuario() throws Exception {
        MockHttpSession session = iniciarSesion("EMPLEADO");

        mockMvc.perform(post("/api/usuarios")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\":\"Ana\",\"email\":\"ana@luany.com\",\"rol\":\"ADMIN\"}"))
                .andExpect(status().isForbidden());

        verify(authService, never()).crearEmpleado(any());
    }

    @Test
    void empleadoNoPuedeListarUsuariosNiModificarRoles() throws Exception {
        MockHttpSession session = iniciarSesion("EMPLEADO");

        mockMvc.perform(get("/api/usuarios").session(session))
                .andExpect(status().isForbidden());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/usuarios/2/rol")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"ADMIN\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/usuarios/2")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\":\"Ana\",\"email\":\"ana@luany.com\",\"rol\":\"ADMIN\",\"estado\":\"INACTIVO\"}"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(usuarioGestionService);
    }

    @Test
    void administradorPuedeListarUsuariosSinExponerCamposSecretos() throws Exception {
        MockHttpSession session = iniciarSesion("ADMIN");
        when(usuarioGestionService.listar()).thenReturn(java.util.List.of(
                new UsuarioGestionResponse(
                        2L, "Ana", null, "ana@luany.com", "ana", "EMPLEADO", "ACTIVO", true)));

        mockMvc.perform(get("/api/usuarios").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].nombreUsuario").value("ana"))
                .andExpect(jsonPath("$[0].rol").value("EMPLEADO"))
                .andExpect(jsonPath("$[0].estado").value("ACTIVO"))
                .andExpect(jsonPath("$[0].debeCambiarPassword").value(true))
                .andExpect(jsonPath("$[0].password").doesNotExist());

        verify(usuarioGestionService).listar();
    }

    @Test
    void administradorPuedeCambiarRolYSeValidaElValor() throws Exception {
        MockHttpSession session = iniciarSesion("ADMIN");
        when(usuarioGestionService.cambiarRol(eq(2L), any(CambiarRolRequest.class), eq("prueba@luany.com")))
                .thenReturn(new UsuarioGestionResponse(
                        2L, "Ana", null, "ana@luany.com", "ana", "ADMIN", "ACTIVO", false));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/usuarios/2/rol")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"ADMIN\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rol").value("ADMIN"))
                .andExpect(jsonPath("$.password").doesNotExist());

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/usuarios/2/rol")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rol\":\"SUPERADMIN\"}"))
                .andExpect(status().isBadRequest());

        verify(usuarioGestionService).cambiarRol(eq(2L), any(CambiarRolRequest.class), eq("prueba@luany.com"));
    }

    @Test
    void administradorPuedeEditarPersonalYSeValidanRolYEstado() throws Exception {
        MockHttpSession session = iniciarSesion("ADMIN");
        when(usuarioGestionService.actualizar(
                eq(2L), any(ActualizarUsuarioRequest.class), eq("prueba@luany.com")))
                .thenReturn(new ResultadoNotificacion<>(new UsuarioGestionResponse(
                        2L, "Ana", "Pérez", "ana@luany.com", "ana", "EMPLEADO", "INACTIVO", false), false));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/usuarios/2")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"nombre":"Ana","apellido":"Pérez","email":"ana@luany.com",
                                 "rol":"EMPLEADO","estado":"INACTIVO"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("INACTIVO"))
                .andExpect(jsonPath("$.email").value("ana@luany.com"))
                .andExpect(jsonPath("$.password").doesNotExist());

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/usuarios/2")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"nombre":"Ana","apellido":"Pérez","email":"ana@luany.com",
                                 "rol":"EMPLEADO","estado":"PAUSADO"}
                                """))
                .andExpect(status().isBadRequest());

        verify(usuarioGestionService, times(1)).actualizar(
                eq(2L), any(ActualizarUsuarioRequest.class), eq("prueba@luany.com"));
    }

    @Test
    void cambioDeCorreoFallidoSeRespondeComoGuardadoConAvisoDeNotificacion() throws Exception {
        MockHttpSession session = iniciarSesion("ADMIN");
        when(usuarioGestionService.actualizar(
                eq(2L), any(ActualizarUsuarioRequest.class), eq("prueba@luany.com")))
                .thenReturn(new ResultadoNotificacion<>(new UsuarioGestionResponse(
                        2L, "Ana", "Pérez", "nuevo@luany.com", "ana", "EMPLEADO", "ACTIVO", false), true));

        mockMvc.perform(put("/api/usuarios/2")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"nombre":"Ana","apellido":"Pérez","email":"nuevo@luany.com",
                                 "rol":"EMPLEADO","estado":"ACTIVO"}
                                """))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Notification-Status", "not-sent"))
                .andExpect(jsonPath("$.email").value("nuevo@luany.com"));
    }

    @Test
    void empleadoConCambioPendienteNoPuedeConsultarProductos() throws Exception {
        MockHttpSession session = iniciarSesion("EMPLEADO", true);

        mockMvc.perform(get("/api/productos").session(session))
                .andExpect(status().isForbidden());

        verifyNoInteractions(productoService);
    }

    @Test
    void empleadoConCambioPendientePuedeConsultarSuSesion() throws Exception {
        MockHttpSession session = iniciarSesion("EMPLEADO", true);
        when(authService.obtenerUsuarioAutenticado("prueba@luany.com"))
                .thenReturn(usuario("EMPLEADO", true));

        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("prueba@luany.com"))
                .andExpect(jsonPath("$.debeCambiarPassword").value(true));

        verify(authService).obtenerUsuarioAutenticado("prueba@luany.com");
    }

    @Test
    void usuarioAnonimoNoPuedeConsultarSuSesion() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void empleadoConCambioPendientePuedeCambiarPasswordYUsarLaMismaSesion() throws Exception {
        MockHttpSession session = iniciarSesion("EMPLEADO", true);
        when(authService.cambiarPassword(eq("prueba@luany.com"), any(), any()))
                .thenReturn(usuario("EMPLEADO", false));
        when(productoService.listar()).thenReturn(java.util.List.of());

        mockMvc.perform(post("/api/auth/cambiar-password")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nuevaPassword\":\"NuevaClaveSegura2026!\",\"confirmarPassword\":\"NuevaClaveSegura2026!\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.debeCambiarPassword").value(false))
                .andExpect(jsonPath("$.password").doesNotExist());

        mockMvc.perform(get("/api/productos").session(session))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));

        verify(authService).cambiarPassword(eq("prueba@luany.com"), any(), any());
        verify(productoService).listar();
    }

    @Test
    void empleadoConCambioPendienteNoPuedeCambiarPasswordSinCsrf() throws Exception {
        MockHttpSession session = iniciarSesion("EMPLEADO", true);

        mockMvc.perform(post("/api/auth/cambiar-password")
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nuevaPassword\":\"NuevaClaveSegura2026!\",\"confirmarPassword\":\"NuevaClaveSegura2026!\"}"))
                .andExpect(status().isForbidden());

        verify(authService, never()).cambiarPassword(any(), any(), any());
    }

    @Test
    void empleadoSinCambioPendientePuedeUsarEndpointAutenticadoDeCambio() throws Exception {
        MockHttpSession session = iniciarSesion("EMPLEADO");
        when(authService.cambiarPassword(eq("prueba@luany.com"), any(), any()))
                .thenReturn(usuario("EMPLEADO", false));

        mockMvc.perform(post("/api/auth/cambiar-password")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"passwordActual\":\"ContrasenaActual2026!\",\"nuevaPassword\":\"NuevaClaveSegura2026!\",\"confirmarPassword\":\"NuevaClaveSegura2026!\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.debeCambiarPassword").value(false));

        verify(authService).cambiarPassword(eq("prueba@luany.com"), any(), any());
    }

    @Test
    void nuevaPasswordDebeCumplirLaLongitudMinima() throws Exception {
        MockHttpSession session = iniciarSesion("EMPLEADO", true);

        mockMvc.perform(post("/api/auth/cambiar-password")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nuevaPassword\":\"corta\",\"confirmarPassword\":\"corta\"}"))
                .andExpect(status().isBadRequest());

        verify(authService, never()).cambiarPassword(any(), any(), any());
    }

    @Test
    void empleadoConCambioPendientePuedeCerrarSesion() throws Exception {
        MockHttpSession session = iniciarSesion("EMPLEADO", true);

        mockMvc.perform(post("/api/auth/logout")
                        .session(session)
                        .with(csrf()))
                .andExpect(status().isNoContent());

        org.junit.jupiter.api.Assertions.assertTrue(session.isInvalid());
        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void limitaLasSesionesConcurrentesPorUsuario() throws Exception {
        MockHttpSession primera = iniciarSesion("ADMIN");
        iniciarSesion("ADMIN");
        iniciarSesion("ADMIN");
        MockHttpSession cuarta = iniciarSesion("ADMIN");

        org.junit.jupiter.api.Assertions.assertTrue(
                sessionRegistry.getSessionInformation(primera.getId()).isExpired());
        org.junit.jupiter.api.Assertions.assertFalse(
                sessionRegistry.getSessionInformation(cuarta.getId()).isExpired());
    }

    @Test
    void administradorPuedeCrearEmpleadoYNoSeDevuelveElHash() throws Exception {
        MockHttpSession session = iniciarSesion("ADMIN");
        ResultadoNotificacion<UsuarioCreadoResponse> resultado = new ResultadoNotificacion<>(
                new UsuarioCreadoResponse(
                        new UsuarioResponse(12L, "Ana", "ana@luany.com", "EMPLEADO", true), "ana"),
                true);
        resultado.marcarNotificacionAceptada();
        when(authService.crearEmpleado(any())).thenReturn(resultado);

        mockMvc.perform(post("/api/usuarios")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\":\"Ana\",\"email\":\"ana@luany.com\",\"rol\":\"ADMIN\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.usuario.rol").value("EMPLEADO"))
                .andExpect(jsonPath("$.nombreUsuario").value("ana"))
                .andExpect(jsonPath("$.passwordTemporal").doesNotExist())
                .andExpect(jsonPath("$.usuario.password").doesNotExist());

        verify(authService).crearEmpleado(any());
    }

    @Test
    void falloDeCorreoSeInformaSinDeshacerLaCreacion() throws Exception {
        MockHttpSession session = iniciarSesion("ADMIN");
        when(authService.crearEmpleado(any())).thenReturn(new ResultadoNotificacion<>(
                new UsuarioCreadoResponse(
                        new UsuarioResponse(12L, "Ana", "ana@luany.com", "EMPLEADO", true), "ana"),
                true));

        mockMvc.perform(post("/api/usuarios")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\":\"Ana\",\"email\":\"ana@luany.com\"}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("X-Notification-Status", "not-sent"))
                .andExpect(jsonPath("$.usuario.email").value("ana@luany.com"))
                .andExpect(jsonPath("$.passwordTemporal").doesNotExist());
    }

    @Test
    void escrituraSinTokenCsrfSeRechazaInclusoParaAdmin() throws Exception {
        MockHttpSession session = iniciarSesion("ADMIN");

        mockMvc.perform(post("/api/usuarios")
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\":\"Ana\",\"email\":\"ana@luany.com\"}"))
                .andExpect(status().isForbidden());

        verify(authService, never()).crearEmpleado(any());
    }

    @Test
    void camposObligatoriosSeValidanAntesDeLlamarAlServicio() throws Exception {
        MockHttpSession session = iniciarSesion("ADMIN");

        mockMvc.perform(post("/api/usuarios")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\":\" \",\"email\":\"ana@luany.com\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());

        mockMvc.perform(post("/api/usuarios")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\":\"Ana\",\"email\":\" \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());

        mockMvc.perform(post("/api/usuarios")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\":\"Ana\",\"email\":\"no-es-correo\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());

        verify(authService, never()).crearEmpleado(any());
    }

    @Test
    void correoDuplicadoSeRespondeComoConflicto() throws Exception {
        MockHttpSession session = iniciarSesion("ADMIN");
        when(authService.crearEmpleado(any())).thenThrow(
                new ResponseStatusException(HttpStatus.CONFLICT, "Ya existe un usuario con ese correo"));

        mockMvc.perform(post("/api/usuarios")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\":\"Ana\",\"email\":\"ana@luany.com\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Ya existe un usuario con ese correo"));
    }

    private MockHttpSession iniciarSesion(String rol) throws Exception {
        return iniciarSesion(rol, false);
    }

    private MockHttpSession iniciarSesion(String rol, boolean debeCambiarPassword) throws Exception {
        prepararInicioSesionOtp(rol, debeCambiarPassword);

        MvcResult inicio = mockMvc.perform(post("/api/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"prueba@luany.com\",\"password\":\"secreta\"}"))
                .andExpect(status().isOk())
                .andReturn();
        MockHttpSession sesionPendiente =
                (MockHttpSession) inicio.getRequest().getSession(false);
        MvcResult verificacion = mockMvc.perform(post("/api/auth/otp/verificar")
                        .session(sesionPendiente)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"codigo\":\"123456\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return (MockHttpSession) verificacion.getRequest().getSession(false);
    }

    private void prepararInicioSesionOtp(String rol, boolean debeCambiarPassword) {
        Usuario usuario = new Usuario();
        usuario.setId(1L);
        usuario.setNombre("Usuario de prueba");
        usuario.setEmail("prueba@luany.com");
        usuario.setRol(rol);
        usuario.setDebeCambiarPassword(debeCambiarPassword);
        when(authService.iniciarVerificacionOtp(any(), anyString(), anyString())).thenReturn(usuario);
        when(otpService.obtenerEstado(any(), anyString()))
                .thenReturn(Optional.of(new OtpService.EstadoOtp(300, 60)));
        when(usuarioRepository.buscarPorEmail("prueba@luany.com")).thenReturn(Optional.of(usuario));
        when(usuarioRepository.buscarPorEmailParaActualizar("prueba@luany.com"))
                .thenReturn(Optional.of(usuario));
    }

    private UsuarioResponse usuario(String rol, boolean debeCambiarPassword) {
        return new UsuarioResponse(
                1L, "Usuario de prueba", "prueba@luany.com", rol, debeCambiarPassword);
    }

    private String extraer(String json, String campo) {
        Matcher matcher = Pattern.compile("\"" + campo + "\":\"([^\"]+)\"").matcher(json);
        if (!matcher.find()) throw new AssertionError("Falta el campo " + campo + " en la respuesta CSRF");
        return matcher.group(1);
    }
}
