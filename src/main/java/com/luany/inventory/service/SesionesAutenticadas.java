package com.luany.inventory.service;

import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

final class SesionesAutenticadas {

    private SesionesAutenticadas() {
    }

    static void expirarDespuesDelCommit(
            SessionRegistry sessionRegistry, String email, String sessionIdExceptuado) {
        List<String> sesionesAExpirar = sessionRegistry.getAllSessions(email, false).stream()
                .map(SessionInformation::getSessionId)
                .filter(sessionId -> !sessionId.equals(sessionIdExceptuado))
                .toList();

        despuesDelCommit(() -> sesionesAExpirar.stream()
                .map(sessionRegistry::getSessionInformation)
                .filter(session -> session != null)
                .forEach(SessionInformation::expireNow));
    }

    static void despuesDelCommit(Runnable accion) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            accion.run();
            return;
        }

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                accion.run();
            }
        });
    }
}
