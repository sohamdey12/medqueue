package com.medqueue.identity.application;

/** Validation shared by the registration and self-profile commands. Passwords are never trimmed. */
public final class ProfileInput {
    private ProfileInput() {}

    public static String email(String value) {
        if (value == null || value.length() > 254 || !wellFormed(value)
                || value.codePoints().anyMatch(Character::isISOControl)) throw invalid();
        String email = BootstrapAdministrator.normalizeEmail(value);
        if (email.codePoints().anyMatch(ProfileInput::space)) throw invalid();
        return email;
    }

    public static String displayName(String value) {
        if (value == null || value.length() > 80 || !wellFormed(value)
                || value.codePoints().anyMatch(Character::isISOControl)) throw invalid();
        String name = value.strip();
        if (name.isEmpty() || name.codePoints().allMatch(ProfileInput::space)) throw invalid();
        return name;
    }

    public static void password(String value) {
        if (value == null || !wellFormed(value)) throw invalid();
        BootstrapAdministrator.validatePassword(value);
    }

    private static boolean space(int cp) { return Character.isWhitespace(cp) || Character.isSpaceChar(cp); }

    private static boolean wellFormed(String value) {
        return value.codePoints().noneMatch(cp -> cp >= Character.MIN_SURROGATE && cp <= Character.MAX_SURROGATE);
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid identity input.");
    }
}
