package vad.dashing.winpatch;

import android.content.SharedPreferences;

/** The way from the request to the installed build, for the installer's screen: what is done, what goes on, what is left. */
final class Steps {
    static final int DONE = 0;
    static final int NOW = 1;
    static final int LATER = 2;
    static final int STOPPED = 3;

    final String text;
    final int state;

    private Steps(String text, int state) {
        this.text = text;
        this.state = state;
    }

    /** {later, now, done} */
    private static final String[][] NAMES = {
            {"Заявка", "Отправляем заявку", "Заявка отправлена"},
            {"Разрешение", "Ждём разрешения", "Установка разрешена"},
            {"Файлы магнитолы, если сборки ещё нет", "Отправляем файлы магнитолы", "Файлы магнитолы отправлены"},
            {"Сборка JetPatch под вашу прошивку", "Готовится сборка под вашу прошивку", "Сборка готова"},
            {"Установка и перезагрузка", "Скачиваем и ставим JetPatch", "JetPatch установлен"},
    };

    static Steps[] of(SharedPreferences p) {
        String state = p.getString("state", "");
        int now = !"1".equals(p.getString("requested", "")) ? -1
                : "pending".equals(state) || "rejected".equals(state) ? 1
                : "need_files".equals(state) ? 2
                : "building".equals(state) ? 3
                : "update".equals(state) ? 4
                : "installed".equals(state) ? 5 : 0;
        boolean sent = !p.getString("fw_done", "").isEmpty();
        Steps[] out = new Steps[NAMES.length];
        for (int i = 0; i < out.length; i++) {
            int s = i < now ? DONE : i > now ? LATER : NOW;
            String text = NAMES[i][s == LATER ? 0 : s == NOW ? 1 : 2];
            if (i == 1 && "rejected".equals(state)) {
                text = "Заявка отклонена";
                s = STOPPED;
            } else if (i == 2 && s == DONE && !sent) {
                text = "Файлы магнитолы не понадобились";
            } else if (i == 4 && s == NOW && !p.getString("cancelled", "").isEmpty()) {
                text = "Загрузка отменена, её можно продолжить";
            }
            out[i] = new Steps(text, s);
        }
        return out;
    }

    /** The server's decision or a build is expected: while the screen is open it is asked more often. */
    static boolean waiting(SharedPreferences p) {
        String state = p.getString("state", "");
        return "1".equals(p.getString("requested", "")) && ("pending".equals(state) || "building".equals(state))
                && p.getString("progress", "").isEmpty() && "0".equals(p.getString("fails", "0"));
    }

    /** What the user can do or expect now; "" when the status line says it all. */
    static String hint(SharedPreferences p) {
        String state = p.getString("state", "");
        if ("pending".equals(state)) {
            return "Можно закрыть программу и ездить: после разрешения всё пойдёт само, и после перезапуска магнитолы тоже.";
        }
        if ("rejected".equals(state)) {
            return "Заявку можно отправить ещё раз.";
        }
        if ("need_files".equals(state)) {
            return "Не выключайте интернет на магнитоле. Если связь оборвётся, отправка продолжится с того же места.";
        }
        if ("building".equals(state)) {
            return "Больше ничего делать не нужно: готовая сборка скачается и встанет сама.";
        }
        if ("update".equals(state)) {
            return "После установки откроется JetPatch и предложит перезагрузить магнитолу.";
        }
        return "";
    }
}
