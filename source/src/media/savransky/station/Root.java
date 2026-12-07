package media.savransky.station;

/** Команды от root (если система его даёт). Возвращает код выхода, -1 — нет root/ошибка. */
final class Root {
    private Root() {}

    static int run(String cmd) {
        if (!Installer.hasRoot()) return -1;
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
            p.waitFor();
            return p.exitValue();
        } catch (Throwable t) {
            return -1;
        }
    }
}
