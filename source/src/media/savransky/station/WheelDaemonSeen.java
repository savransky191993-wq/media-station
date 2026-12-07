package media.savransky.station;

/** Служба колеса присылает «ping» каждые 3 с — так приложение знает, что она работает. */
final class WheelDaemonSeen {
    static volatile long at = 0;

    static boolean alive() { return System.currentTimeMillis() - at < 10000; }
}
