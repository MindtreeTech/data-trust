package com.datatrust.security;

/** Application roles (Entra app roles in prod, JWT {@code roles} claim in both modes). */
public final class Roles {

    public static final String CONSUMER = "DataConsumer";
    public static final String OWNER = "DataOwner";
    public static final String STEWARD = "DataSteward";
    public static final String ENGINEER = "DataEngineer";
    public static final String OFFICE_LEAD = "DataOfficeLead";
    public static final String ADMIN = "Admin";
    public static final String PIPELINE = "Pipeline";

    private Roles() {
    }
}
