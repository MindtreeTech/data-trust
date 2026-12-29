package com.datatrust.security;

import java.util.List;
import java.util.Optional;

/** Seeded dev personas (contract section 4). Person ids match dt.person seed rows. */
public final class DevPersonas {

    public record Persona(String persona, String id, String name, List<String> roles, List<String> domains) {
    }

    private static final List<String> ALL = List.of(CurrentUser.ALL_DOMAINS);

    public static final List<Persona> ALL_PERSONAS = List.of(
            new Persona("consumer", "p-consumer", "L. Analyst", List.of(Roles.CONSUMER), ALL),
            new Persona("owner", "p-owner", "Finance Data (F. Owner)", List.of(Roles.OWNER, Roles.CONSUMER), List.of("FIN")),
            new Persona("owner2", "p-owner2", "Procurement (P. Owner)", List.of(Roles.OWNER, Roles.CONSUMER), List.of("PROC")),
            new Persona("steward", "p-steward", "S. Steward · Data Office",
                    List.of(Roles.STEWARD, Roles.OFFICE_LEAD, Roles.CONSUMER), ALL),
            new Persona("engineer", "p-engineer", "Data Engineering (D. Engineer)", List.of(Roles.ENGINEER, Roles.CONSUMER), ALL),
            new Persona("admin", "p-admin", "Platform Admin", List.of(Roles.ADMIN, Roles.CONSUMER, Roles.OWNER, Roles.STEWARD,
                    Roles.OFFICE_LEAD, Roles.ENGINEER), ALL),
            new Persona("pipeline", "p-pipeline", "quality-engine", List.of(Roles.PIPELINE), ALL));

    private DevPersonas() {
    }

    public static Optional<Persona> find(String persona) {
        return ALL_PERSONAS.stream().filter(p -> p.persona().equalsIgnoreCase(persona)).findFirst();
    }
}
