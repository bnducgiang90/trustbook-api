package org.klkt.klktaccouting.integration.mail;

/** Opens package-private helpers of MailModels to tests in other packages. */
public final class MailModelsAccess {
    private MailModelsAccess() {}
    public static String declineReason(Object code, Object evidence) { return MailModels.declineReason(code, evidence); }
}
