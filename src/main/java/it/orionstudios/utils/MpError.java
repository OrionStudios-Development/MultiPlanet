package it.orionstudios.utils;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Central registry of every MultiPlanet error code.
 *
 * <p>Codes flagged as {@link #adminHandled()} are the ones the public error table marks with a
 * final dot: they must be reported to the server administrators, so the log line carries the
 * support link automatically.</p>
 */
public enum MpError {

    INTERNAL_ERROR("MP-001", "INTERNAL_ERROR", "Internal error", true),
    API_TIMEOUT("MP-101", "API_TIMEOUT", "Translation provider timed out", false),
    AUTH_FAIL("MP-102", "AUTH_FAIL", "Plugin key missing from our databases", true),
    CONN_FAIL("MP-103", "CONN_FAIL", "Connection failed between MultiPlanet and the API", true),
    PLY_NT_FOUND("MP-104", "PLY_NT_FOUND", "Player not found in the current session", false),
    API_STATS("MP-108", "API_STATS", "Stats API error", true),
    API_STATS_FLUSH("MP-108.1", "API_STATS", "Stats API flush error", false),
    API_FAIL("MP-109", "API_FAIL", "License key request took more than 5s", true),
    KEY_ERR("MP-110", "KEY_ERR", "License key not found", true),
    PKT_ERR("MP-111", "PKT_ERR", "PacketListener error", true),
    PKT_ERR_HOLO("MP-111.1", "PKT_ERR", "Hologram packet error", true),
    PKT_ERR_HOLO_RESTORE("MP-111.2", "PKT_ERR", "Hologram restore error", true),
    PKT_ERR_HOLO_COMMAND("MP-111.3", "PKT_ERR", "Hologram command translate error", true),
    HLO_ERR_UPDATE("MP-111.4", "HLO_ERR", "Hologram updating error", true),
    CCH_ERR("MP-112", "CCH_ERR", "Cache restore error", false),
    HLO_ERR_START("MP-113", "HLO_ERR", "Hologram hook failed on start", true),
    HLO_ERR_TRANSLATE("MP-113.3", "HLO_ERR", "Hologram translate failure", true),
    EXT_ERR_FOLDER("MP-200", "EXT_ERR", "Unable to create the extensions folder", true),
    DB_LOCKED("MP-201", "DB_LOCKED", "Local translation store refused a write", false),
    EXT_ERR_DESCRIPTOR("MP-201.1", "EXT_ERR", "Extension descriptor not valid", false),
    EXT_ERR_API("MP-201.2", "EXT_ERR", "Extension API version not supported", false),
    EXT_ERR_DUPLICATE("MP-201.3", "EXT_ERR", "Duplicated extension id", false),
    EXT_ERR_READ("MP-201.4", "EXT_ERR", "Unable to read the extension", false),
    EXT_ERR_MISSING_YML("MP-202", "EXT_ERR", "extension.yml missing", true),
    EXT_ERR_ASSET("MP-205", "EXT_ERR", "Invalid asset type", true),
    EXT_ERR_SHUTDOWN("MP-206", "EXT_ERR", "Extension shutdown error", true),
    OVERLOAD("MP-301", "OVERLOAD", "Too many pending translation requests", false),
    PKT_LOSS("MP-401", "PKT_LOSS", "A GUI packet was lost", false),
    AI_JSON_ERR("MP-501", "AI_JSON_ERR", "The AI replied with malformed JSON", true),
    DPN_MSN("MP-601", "DPN_MSN", "Dependency missing", false);

    private static final String SUPPORT = "open a ticket on discord.orionstudios.it";

    private final String code;
    private final String tag;
    private final String description;
    private final boolean adminHandled;

    MpError(String code, String tag, String description, boolean adminHandled) {
        this.code = code;
        this.tag = tag;
        this.description = description;
        this.adminHandled = adminHandled;
    }

    public String code() {
        return code;
    }

    public String tag() {
        return tag;
    }

    public String description() {
        return description;
    }

    /** True when the public error table marks this code as "contact an administrator". */
    public boolean adminHandled() {
        return adminHandled;
    }

    public String format(String detail) {
        StringBuilder message = new StringBuilder(code).append(' ').append(tag).append(": ");
        message.append(detail == null || detail.isBlank() ? description : detail);
        if (adminHandled) message.append(" (").append(SUPPORT).append(')');
        return message.toString();
    }

    public void warn(Logger logger, String detail) {
        log(logger, Level.WARNING, detail, null);
    }

    public void warn(Logger logger, String detail, Throwable error) {
        log(logger, Level.WARNING, detail, error);
    }

    public void severe(Logger logger, String detail, Throwable error) {
        log(logger, Level.SEVERE, detail, error);
    }

    public void log(Logger logger, Level level, String detail, Throwable error) {
        if (logger == null) return;
        if (error == null) logger.log(level, format(detail));
        else logger.log(level, format(detail), error);
    }
}
