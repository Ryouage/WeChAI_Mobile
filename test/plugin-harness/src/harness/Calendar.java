package harness;

/** Clock used by the BeanShell quiet-hours check during harness scenarios. */
public final class Calendar {
    public static final int HOUR_OF_DAY = java.util.Calendar.HOUR_OF_DAY;
    public static final int MINUTE = java.util.Calendar.MINUTE;
    static volatile int minuteOfDay = -1;

    private final java.util.Calendar clock;

    private Calendar(java.util.Calendar clock) {
        this.clock = clock;
    }

    public static Calendar getInstance() {
        java.util.Calendar clock = java.util.Calendar.getInstance();
        int minute = minuteOfDay;
        if (minute >= 0) {
            clock.set(HOUR_OF_DAY, minute / 60);
            clock.set(MINUTE, minute % 60);
        }
        return new Calendar(clock);
    }

    public int get(int field) {
        return clock.get(field);
    }
}
