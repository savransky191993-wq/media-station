package media.savransky.station;

/** Команды от root (если система его даёт). Возвращает код выхода, -1 — нет root/ошибка. */
final class Root {
    private Root() {}

    /** Вывод команды от root или null. */
    static String out(String cmd) {
        if (!Installer.hasRoot()) return null;
        try {
            Process p = Runtime.getRuntime().exec(new String[]{Installer.suPath, "-c", cmd});
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            Net.copy(p.getInputStream(), b, null);
            p.waitFor();
            return b.toString("UTF-8");
        } catch (Throwable t) {
            return null;
        }
    }

    static int run(String cmd) {
        if (!Installer.hasRoot()) return -1;
        try {
            Process p = Runtime.getRuntime().exec(new String[]{Installer.suPath, "-c", cmd});
            p.waitFor();
            return p.exitValue();
        } catch (Throwable t) {
            return -1;
        }
    }
}
