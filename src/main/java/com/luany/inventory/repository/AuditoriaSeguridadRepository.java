package com.luany.inventory.repository;

import com.luany.inventory.model.AuditoriaSeguridad;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;

public interface AuditoriaSeguridadRepository extends JpaRepository<AuditoriaSeguridad, Long> {
    boolean existsByTipoEventoAndFechaAfter(String tipoEvento, LocalDateTime fecha);
}
