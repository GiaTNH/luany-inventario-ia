package com.luany.inventory.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Entity
@Table(name = "codigos_otp",
        indexes = {
                @Index(name = "idx_otp_usuario", columnList = "usuario_id"),
                @Index(name = "idx_otp_usuario_flujo", columnList = "usuario_id, auth_flujo_id"),
                @Index(name = "idx_otp_usuario_creado", columnList = "usuario_id, creado_en")
        })
@Getter
@Setter
@NoArgsConstructor
public class CodigoOtp {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "usuario_id", nullable = false,
            foreignKey = @ForeignKey(name = "fk_otp_usuario"))
    private Usuario usuario;

    /** Hash BCrypt del código — nunca se almacena en texto plano. */
    @Column(name = "codigo_hash", nullable = false, length = 100)
    private String codigoHash;

    @Column(name = "auth_flujo_id", nullable = false, length = 36)
    private String authFlujoId;

    @Column(name = "expira_en", nullable = false, columnDefinition = "DATETIME(6)")
    private LocalDateTime expiraEn;

    @Column(name = "utilizado_en", columnDefinition = "DATETIME(6)")
    private LocalDateTime utilizadoEn;

    @Column(name = "creado_en", nullable = false, columnDefinition = "DATETIME(6)")
    private LocalDateTime creadoEn;

    /** Intentos de verificación fallidos para este código. */
    @Column(name = "intentos_fallidos", nullable = false)
    private int intentosFallidos = 0;

    /** IP desde la que se solicitó el código. */
    @Column(name = "ip_solicitud", length = 45)
    private String ipSolicitud;
}
