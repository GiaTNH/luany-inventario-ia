-- Migration: persist single-use email OTP challenges for two-factor login.
-- Apply this migration to each application database before deploying the 2FA code.
CREATE TABLE `codigos_otp` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `usuario_id` BIGINT NOT NULL,
  `codigo_hash` VARCHAR(100) NOT NULL,
  `auth_flujo_id` VARCHAR(36) NOT NULL,
  `expira_en` DATETIME(6) NOT NULL,
  `utilizado_en` DATETIME(6) NULL,
  `creado_en` DATETIME(6) NOT NULL,
  `intentos_fallidos` INT NOT NULL DEFAULT 0,
  `ip_solicitud` VARCHAR(45) NULL,
  PRIMARY KEY (`id`),
  KEY `idx_otp_usuario` (`usuario_id`),
  KEY `idx_otp_usuario_flujo` (`usuario_id`, `auth_flujo_id`),
  KEY `idx_otp_usuario_creado` (`usuario_id`, `creado_en`),
  CONSTRAINT `fk_otp_usuario`
    FOREIGN KEY (`usuario_id`) REFERENCES `usuarios` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
