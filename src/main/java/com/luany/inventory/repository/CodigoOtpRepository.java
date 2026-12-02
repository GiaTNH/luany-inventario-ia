package com.luany.inventory.repository;

import com.luany.inventory.model.CodigoOtp;
import com.luany.inventory.model.Usuario;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;

public interface CodigoOtpRepository extends JpaRepository<CodigoOtp, Long> {

    /** Busca y bloquea el código activo del usuario y proceso de autenticación. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT c FROM CodigoOtp c
            WHERE c.usuario = :usuario
              AND c.authFlujoId = :authFlujoId
              AND c.utilizadoEn IS NULL
              AND c.expiraEn > :ahora
            """)
    Optional<CodigoOtp> buscarActivoPorUsuarioYFlujo(
            @Param("usuario") Usuario usuario,
            @Param("authFlujoId") String authFlujoId,
            @Param("ahora") LocalDateTime ahora);

    @Query("""
            SELECT c FROM CodigoOtp c
            WHERE c.usuario = :usuario
              AND c.authFlujoId = :authFlujoId
              AND c.utilizadoEn IS NULL
              AND c.expiraEn > :ahora
            """)
    Optional<CodigoOtp> buscarActivoParaEstado(
            @Param("usuario") Usuario usuario,
            @Param("authFlujoId") String authFlujoId,
            @Param("ahora") LocalDateTime ahora);

    /** Invalida todos los códigos anteriores del usuario (marca como utilizados). */
    @Modifying
    @Query("""
            UPDATE CodigoOtp c
            SET c.utilizadoEn = :ahora
            WHERE c.usuario = :usuario
              AND c.utilizadoEn IS NULL
            """)
    int invalidarTodos(
            @Param("usuario") Usuario usuario,
            @Param("ahora") LocalDateTime ahora);

    @Modifying
    @Query("""
            UPDATE CodigoOtp c
            SET c.utilizadoEn = :ahora
            WHERE c.usuario = :usuario
              AND c.authFlujoId = :authFlujoId
              AND c.utilizadoEn IS NULL
            """)
    int invalidarFlujo(
            @Param("usuario") Usuario usuario,
            @Param("authFlujoId") String authFlujoId,
            @Param("ahora") LocalDateTime ahora);

    /** Cuenta los códigos creados por un usuario en la ventana de tiempo (anti-spam). */
    @Query("""
            SELECT COUNT(c) FROM CodigoOtp c
            WHERE c.usuario = :usuario
              AND c.creadoEn > :desde
            """)
    long contarCreadosDesde(
            @Param("usuario") Usuario usuario,
            @Param("desde") LocalDateTime desde);

    @Query("""
            SELECT MAX(c.creadoEn) FROM CodigoOtp c
            WHERE c.usuario = :usuario
            """)
    LocalDateTime obtenerUltimaCreacionPorUsuario(@Param("usuario") Usuario usuario);
}
