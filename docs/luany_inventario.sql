CREATE TABLE `auditoria_seguridad` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `fecha` datetime(6) NOT NULL,
  `usuario_relacionado` varchar(120) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `tipo_evento` varchar(80) COLLATE utf8mb4_unicode_ci NOT NULL,
  `resultado` varchar(30) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `ip` varchar(45) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `descripcion` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_auditoria_tipo_fecha` (`tipo_evento`, `fecha`),
  KEY `idx_auditoria_usuario_fecha` (`usuario_relacionado`, `fecha`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `bloqueos_ip` (
  `ip` varchar(45) NOT NULL,
  `intentos` int NOT NULL,
  `primera_vez` datetime(6) NOT NULL,
  `ultima_vez` datetime(6) NOT NULL,
  `bloqueado_hasta` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`ip`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `categorias` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `nombre` varchar(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UKqcog8b7hps1hioi9onqwjdt6y` (`nombre`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `clientes` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `nombre` varchar(120) COLLATE utf8mb4_unicode_ci NOT NULL,
  `tipo_documento` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL,
  `numero_documento` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL,
  `telefono` varchar(20) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `direccion` varchar(200) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_clientes_documento` (`numero_documento`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `proveedores` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `nombre` varchar(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `telefono` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `ruc` varchar(20) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `correo` varchar(120) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `direccion` varchar(200) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `estado` varchar(20) COLLATE utf8mb4_unicode_ci DEFAULT 'ACTIVO',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_proveedores_ruc` (`ruc`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `usuarios` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `email` varchar(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `nombre_usuario` varchar(100) COLLATE utf8mb4_unicode_ci NOT NULL,
  `nombre` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `password` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `rol` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `apellido` varchar(100) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `estado` varchar(20) COLLATE utf8mb4_unicode_ci DEFAULT 'ACTIVO',
  `debe_cambiar_password` tinyint(1) NOT NULL DEFAULT '0',
  `bloqueado_hasta` datetime(6) DEFAULT NULL,
  `bloqueado_manual` tinyint(1) NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `UKkfsp0s1tflm1cwlj8idhqsad0` (`email`),
  UNIQUE KEY `uk_usuarios_nombre_usuario` (`nombre_usuario`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `bloqueos_historial` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `usuario_id` bigint NOT NULL,
  `tipo` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL,
  `accion` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL,
  `fecha` datetime(6) NOT NULL,
  `fecha_vigencia_hasta` datetime(6) DEFAULT NULL,
  `motivo` varchar(200) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `realizado_por` varchar(120) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `ip` varchar(45) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_bloqueos_usuario_fecha` (`usuario_id`, `fecha`),
  CONSTRAINT `fk_bloqueos_usuario`
    FOREIGN KEY (`usuario_id`) REFERENCES `usuarios` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `codigos_otp` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `usuario_id` bigint NOT NULL,
  `codigo_hash` varchar(100) COLLATE utf8mb4_unicode_ci NOT NULL,
  `auth_flujo_id` varchar(36) COLLATE utf8mb4_unicode_ci NOT NULL,
  `expira_en` datetime(6) NOT NULL,
  `utilizado_en` datetime(6) DEFAULT NULL,
  `creado_en` datetime(6) NOT NULL,
  `intentos_fallidos` int NOT NULL DEFAULT '0',
  `ip_solicitud` varchar(45) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_otp_usuario` (`usuario_id`),
  KEY `idx_otp_usuario_flujo` (`usuario_id`, `auth_flujo_id`),
  KEY `idx_otp_usuario_creado` (`usuario_id`, `creado_en`),
  CONSTRAINT `fk_otp_usuario`
    FOREIGN KEY (`usuario_id`) REFERENCES `usuarios` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `intentos_seguridad` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `identificador` varchar(120) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `usuario_id` bigint DEFAULT NULL,
  `ip` varchar(45) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `resultado` varchar(30) COLLATE utf8mb4_unicode_ci NOT NULL,
  `tipo` varchar(80) COLLATE utf8mb4_unicode_ci NOT NULL,
  `fecha` datetime(6) NOT NULL,
  `descripcion` varchar(200) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_intentos_identificador_fecha` (`identificador`, `fecha`),
  KEY `idx_intentos_ip_fecha` (`ip`, `fecha`),
  KEY `fk_intentos_usuario` (`usuario_id`),
  CONSTRAINT `fk_intentos_usuario`
    FOREIGN KEY (`usuario_id`) REFERENCES `usuarios` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `productos` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `nombre` varchar(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `precio` double NOT NULL,
  `stock_actual` int NOT NULL,
  `stock_maximo` int NOT NULL,
  `stock_minimo` int NOT NULL,
  `categoria_id` bigint NOT NULL,
  `proveedor_id` bigint NOT NULL,
  `codigo` varchar(50) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `descripcion` varchar(200) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `activo` tinyint(1) NOT NULL DEFAULT '1',
  `fecha_creacion` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_productos_codigo` (`codigo`),
  KEY `FK2fwq10nwymfv7fumctxt9vpgb` (`categoria_id`),
  KEY `FK4s80lxlx2fkci25fcx4r0nbex` (`proveedor_id`),
  CONSTRAINT `FK2fwq10nwymfv7fumctxt9vpgb`
    FOREIGN KEY (`categoria_id`) REFERENCES `categorias` (`id`),
  CONSTRAINT `FK4s80lxlx2fkci25fcx4r0nbex`
    FOREIGN KEY (`proveedor_id`) REFERENCES `proveedores` (`id`),
  CONSTRAINT `chk_productos_precio` CHECK ((`precio` >= 0)),
  CONSTRAINT `chk_productos_stock` CHECK ((`stock_actual` >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `movimientos` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `cantidad` int NOT NULL,
  `fecha` datetime(6) NOT NULL,
  `observacion` varchar(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `tipo` enum('ENTRADA','SALIDA','VENTA','CREACION','EDICION')
    CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `producto_id` bigint NOT NULL,
  `usuario_id` bigint DEFAULT NULL,
  `stock_anterior` int DEFAULT NULL,
  `stock_nuevo` int DEFAULT NULL,
  `salida` int GENERATED ALWAYS AS (
    IF(`tipo` IN ('SALIDA','VENTA'), `cantidad`, 0)
  ) VIRTUAL,
  PRIMARY KEY (`id`),
  KEY `FK114r6r1i2sn7g9i8qtou9ui8s` (`producto_id`),
  KEY `fk_movimiento_usuario` (`usuario_id`),
  CONSTRAINT `FK114r6r1i2sn7g9i8qtou9ui8s`
    FOREIGN KEY (`producto_id`) REFERENCES `productos` (`id`),
  CONSTRAINT `fk_movimiento_usuario`
    FOREIGN KEY (`usuario_id`) REFERENCES `usuarios` (`id`),
  CONSTRAINT `chk_mov_cantidad` CHECK ((`cantidad` >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `pedidos` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `fecha_pedido` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `estado` varchar(30) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'PENDIENTE',
  `fecha_estimada_entrega` date DEFAULT NULL,
  `proveedor_id` bigint NOT NULL,
  `usuario_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_pedidos_proveedor` (`proveedor_id`),
  KEY `idx_pedidos_usuario` (`usuario_id`),
  CONSTRAINT `fk_pedido_proveedor`
    FOREIGN KEY (`proveedor_id`) REFERENCES `proveedores` (`id`),
  CONSTRAINT `fk_pedido_usuario`
    FOREIGN KEY (`usuario_id`) REFERENCES `usuarios` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `notas_venta` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `numero_nota` varchar(30) COLLATE utf8mb4_unicode_ci NOT NULL,
  `fecha_emision` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `total` decimal(12,2) NOT NULL DEFAULT '0.00',
  `estado` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'EMITIDA',
  `usuario_id` bigint NOT NULL,
  `cliente_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_notas_venta_numero` (`numero_nota`),
  KEY `idx_notas_venta_usuario` (`usuario_id`),
  KEY `idx_notas_venta_cliente` (`cliente_id`),
  CONSTRAINT `fk_nota_cliente`
    FOREIGN KEY (`cliente_id`) REFERENCES `clientes` (`id`),
  CONSTRAINT `fk_nota_usuario`
    FOREIGN KEY (`usuario_id`) REFERENCES `usuarios` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `recepciones_pedido` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `pedido_id` bigint NOT NULL,
  `usuario_id` bigint NOT NULL,
  `clave_idempotencia` varchar(36) COLLATE utf8mb4_unicode_ci NOT NULL,
  `fecha` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_recepciones_pedido_idempotencia` (`clave_idempotencia`),
  KEY `idx_recepciones_pedido_pedido` (`pedido_id`),
  KEY `idx_recepciones_pedido_usuario` (`usuario_id`),
  CONSTRAINT `fk_recepciones_pedido_pedido`
    FOREIGN KEY (`pedido_id`) REFERENCES `pedidos` (`id`),
  CONSTRAINT `fk_recepciones_pedido_usuario`
    FOREIGN KEY (`usuario_id`) REFERENCES `usuarios` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `detalle_pedido` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `pedido_id` bigint NOT NULL,
  `producto_id` bigint NOT NULL,
  `cantidad` int NOT NULL,
  `precio` decimal(12,2) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_detalle_pedido_pedido` (`pedido_id`),
  KEY `idx_detalle_pedido_producto` (`producto_id`),
  CONSTRAINT `fk_detalle_pedido_pedido`
    FOREIGN KEY (`pedido_id`) REFERENCES `pedidos` (`id`),
  CONSTRAINT `fk_detalle_pedido_producto`
    FOREIGN KEY (`producto_id`) REFERENCES `productos` (`id`),
  CONSTRAINT `chk_detalle_pedido_cantidad` CHECK ((`cantidad` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `detalle_venta` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `nota_venta_id` bigint NOT NULL,
  `producto_id` bigint NOT NULL,
  `cantidad` int NOT NULL,
  `precio_unitario` decimal(12,2) NOT NULL,
  `subtotal` decimal(12,2) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_detalle_venta_nota` (`nota_venta_id`),
  KEY `idx_detalle_venta_producto` (`producto_id`),
  CONSTRAINT `fk_detalle_venta_nota`
    FOREIGN KEY (`nota_venta_id`) REFERENCES `notas_venta` (`id`),
  CONSTRAINT `fk_detalle_venta_producto`
    FOREIGN KEY (`producto_id`) REFERENCES `productos` (`id`),
  CONSTRAINT `chk_detalle_venta_cantidad` CHECK ((`cantidad` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `registro_inicial` (
  `id` tinyint NOT NULL,
  `completado` tinyint(1) NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  CONSTRAINT `chk_registro_inicial_id` CHECK ((`id` = 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `tokens_recuperacion_password` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `usuario_id` bigint NOT NULL,
  `token_hash` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL,
  `expira_en` datetime(6) NOT NULL,
  `utilizado_en` datetime(6) DEFAULT NULL,
  `creado_en` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_token_recuperacion_hash` (`token_hash`),
  KEY `idx_token_recuperacion_usuario` (`usuario_id`),
  CONSTRAINT `fk_token_recuperacion_usuario`
    FOREIGN KEY (`usuario_id`) REFERENCES `usuarios` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `detalle_recepcion_pedido` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `recepcion_id` bigint NOT NULL,
  `detalle_pedido_id` bigint NOT NULL,
  `cantidad` int NOT NULL,
  `movimiento_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_detalle_recepcion_movimiento` (`movimiento_id`),
  KEY `idx_detalle_recepcion_recepcion` (`recepcion_id`),
  KEY `idx_detalle_recepcion_pedido` (`detalle_pedido_id`),
  CONSTRAINT `fk_detalle_recepcion_detalle`
    FOREIGN KEY (`detalle_pedido_id`) REFERENCES `detalle_pedido` (`id`),
  CONSTRAINT `fk_detalle_recepcion_movimiento`
    FOREIGN KEY (`movimiento_id`) REFERENCES `movimientos` (`id`),
  CONSTRAINT `fk_detalle_recepcion_recepcion`
    FOREIGN KEY (`recepcion_id`) REFERENCES `recepciones_pedido` (`id`),
  CONSTRAINT `chk_detalle_recepcion_cantidad` CHECK ((`cantidad` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- En Aiven, registro_inicial ya contiene una fila con completado = TRUE.
-- Ejecutar solo en una base nueva; no ejecutar si registro_inicial ya contiene su fila.
INSERT INTO `registro_inicial` (`id`, `completado`) VALUES (1, FALSE);
