package net.ucucraft.weather.worldevents.lang;

public enum Msg {

    PREFIX("prefix"),
    HELP_HEADER("help.header"),
    HELP_LIST("help.list"),
    HELP_INFO("help.info"),
    HELP_START("help.start"),
    HELP_STOP("help.stop"),
    HELP_SCHEDULE("help.schedule"),
    HELP_CANCEL("help.cancel"),
    HELP_TIME("help.time"),
    HELP_RELOAD("help.reload"),

    STATE_RUNNING("state.running"),
    STATE_IDLE("state.idle"),
    NEVER("never"),

    EVENT_STARTED("event.started"),
    EVENT_STOPPED("event.stopped"),

    UNKNOWN_EVENT("command.unknown-event"),
    INVALID_DURATION("command.invalid-duration"),
    INVALID_TIME("command.invalid-time"),
    INVALID_RANGE("command.invalid-range"),

    LIST_HEADER("command.list.header"),
    LIST_ENTRY("command.list.entry"),
    LIST_EMPTY("command.list.empty"),

    INFO_HEADER("command.info.header"),
    INFO_STATE("command.info.state"),
    INFO_DURATION("command.info.duration"),
    INFO_SCHEDULE("command.info.schedule"),
    INFO_NEXT_RUN("command.info.next-run"),
    INFO_NO_NEXT_RUN("command.info.no-next-run"),
    INFO_ENDS_IN("command.info.ends-in"),

    JOIN_ACTIVE("event.join-active"),
    JOIN_TIMED("event.join-timed"),

    START_SUCCESS("command.start.success"),
    START_ALREADY_RUNNING("command.start.already-running"),

    STOP_SUCCESS("command.stop.success"),
    STOP_NOT_RUNNING("command.stop.not-running"),

    SCHEDULE_SET("command.schedule.set"),

    CANCEL_SUCCESS("command.cancel.success"),
    CANCEL_NOTHING("command.cancel.nothing"),

    TIME_UPDATED("command.time.updated"),

    RELOAD_SUCCESS("command.reload.success"),
    RELOAD_FAILED("command.reload.failed"),

    BLIGHT_UNAVAILABLE("event.blight.unavailable"),
    BLIGHT_BUSY("event.blight.busy"),
    BLIGHT_NO_REGION("event.blight.no-region"),
    BLIGHT_SPREADING("event.blight.spreading"),
    BLIGHT_ACTIVE("event.blight.active"),
    BLIGHT_LOCATION("event.blight.location"),
    BLIGHT_OUTRO_DARKNESS("event.blight.outro.darkness"),
    BLIGHT_OUTRO_TELEPORT("event.blight.outro.teleport"),
    BLIGHT_RESTORING("event.blight.restoring"),
    BLIGHT_RESTORED("event.blight.restored"),
    BLIGHT_RECOVERED("event.blight.recovered"),
    BLIGHT_BLOCKS_LOST_WARNING("event.blight.blocks-lost-warning"),

    RIFT_NO_NETHER("event.rift.no-nether"),
    RIFT_NO_SPOT("event.rift.no-spot"),
    RIFT_SOON("event.rift.soon"),
    RIFT_SOON_NEAR("event.rift.soon-near"),
    RIFT_OPENED("event.rift.opened"),
    RIFT_OPENED_NEAR("event.rift.opened-near"),
    RIFT_LOCATION("event.rift.location"),
    RIFT_LOCATION_NEAR("event.rift.location-near"),
    RIFT_BOSSBAR("event.rift.bossbar"),
    RIFT_WARNING("event.rift.warning"),
    RIFT_WARNING_TITLE("event.rift.warning-title"),
    RIFT_WARNING_SUBTITLE("event.rift.warning-subtitle"),
    RIFT_LOST("event.rift.lost"),
    RIFT_CLOSED_AWAY("event.rift.closed-away"),
    RIFT_DEATH("event.rift.death"),
    RIFT_RESCUED("event.rift.rescued"),
    RIFT_PORTAL_BLOCKED("event.rift.portal-blocked");

    private final String path;

    Msg(String path) {
        this.path = path;
    }

    public String path() {
        return path;
    }
}
