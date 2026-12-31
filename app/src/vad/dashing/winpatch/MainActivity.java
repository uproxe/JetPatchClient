package vad.dashing.winpatch;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * JetPatch installer: «Запросить установку», «Отменить загрузку» while a build is downloaded, «Перезагрузить ГУ» and,
 * when a build does not go in, «Установить вручную». The card shows the steps from the request to the installed build.
 * After the request is approved the JetPatch build for this head unit's firmware comes from the server and replaces
 * this app; logs are asked for from the server.
 */
public final class MainActivity extends Activity {
    private static final int BG = 0xff111418;
    private static final int CARD = 0xff1c2128;
    private static final int TEXT = 0xffeef1f4;
    private static final int TEXT2 = 0xff9aa4b0;
    private static final int PRIMARY = 0xff3fa7d6;
    private static final int GREEN = 0xff3fbf7f;
    private static final int RED = 0xffe05a5a;
    /** Pause between two questions to the server while the screen is open and an answer is expected. */
    private static final long ASK_MS = 20000;
    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView car;
    private TextView about;
    private String vin = "VIN";
    private TextView[] steps;
    private TextView status;
    private TextView hint;
    private long asked;
    private Button button;
    private Button hand;
    private Button cancel;
    private Button reboot;
    private float dp = 1f;
    private boolean shown;

    private int px(float v) {
        return (int) (v * dp + 0.5f);
    }

    private TextView text(float size, int color) {
        TextView t = new TextView(this);
        t.setTextSize(2, size);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    private GradientDrawable round(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(px(14));
        return g;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            dp = getResources().getDisplayMetrics().density;
        } catch (Throwable ignored) {
            // 1
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(round(BG));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(px(28), px(24), px(28), px(24));
        scroll.addView(root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = text(24, TEXT);
        title.setText("JetPatch");
        root.addView(title);
        about = text(16, TEXT2);
        about.setText("JetPatchClient 2.4.3 · Jetour Dashing · V00.05.09. Подключите ГУ к Wi-Fi и нажмите «Запросить установку». Одобрение сохраняется за автомобилем после удаления клиента.");
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sl.setMargins(0, px(8), 0, px(16));
        root.addView(about, sl);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(CARD));
        card.setPadding(px(18), px(16), px(18), px(16));
        TextView fw = text(15, TEXT2);
        fw.setText("Прошивка: " + Build.DISPLAY);
        card.addView(fw);
        String masked = OnlineDevice.vinMasked(OnlineDevice.normalizeVin(OnlineDevice.sysprop(OnlineDevice.VIN_PROP)));
        vin = masked.isEmpty() ? "VIN" : "VIN: " + masked;
        car = text(15, TEXT2);
        car.setPadding(0, px(4), 0, px(8));
        card.addView(car);
        steps = new TextView[Steps.of(Online.prefs(this)).length];
        for (int i = 0; i < steps.length; i++) {
            steps[i] = text(17, TEXT2);
            steps[i].setPadding(0, px(3), 0, px(3));
            card.addView(steps[i]);
        }
        status = text(17, TEXT);
        status.setPadding(0, px(12), 0, 0);
        card.addView(status);
        hint = text(15, TEXT2);
        hint.setPadding(0, px(4), 0, 0);
        card.addView(hint);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cl.setMargins(0, 0, 0, px(16));
        root.addView(card, cl);

        button = new Button(this);
        button.setAllCaps(false);
        button.setTextSize(2, 18);
        button.setTextColor(0xff06121a);
        button.setBackground(round(PRIMARY));
        button.setPadding(px(18), px(16), px(18), px(16));
        root.addView(button, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        button.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                click();
            }
        });
        hand = new Button(this);
        hand.setAllCaps(false);
        hand.setTextSize(2, 18);
        hand.setTextColor(0xff06121a);
        hand.setBackground(round(PRIMARY));
        hand.setPadding(px(18), px(16), px(18), px(16));
        hand.setText("Установить вручную");
        hand.setVisibility(View.GONE);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hl.setMargins(0, px(12), 0, 0);
        root.addView(hand, hl);
        hand.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                HandInstall.start(getApplicationContext());
                render();
            }
        });
        cancel = new Button(this);
        cancel.setAllCaps(false);
        cancel.setTextSize(2, 18);
        cancel.setTextColor(TEXT);
        cancel.setBackground(round(CARD));
        cancel.setPadding(px(18), px(16), px(18), px(16));
        cancel.setText("Отменить загрузку");
        cancel.setVisibility(View.GONE);
        LinearLayout.LayoutParams xl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        xl.setMargins(0, px(12), 0, 0);
        root.addView(cancel, xl);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Online.cancel(getApplicationContext());
                render();
            }
        });
        reboot = new Button(this);
        reboot.setAllCaps(false);
        reboot.setTextSize(2, 16);
        reboot.setTextColor(TEXT);
        reboot.setBackground(round(CARD));
        reboot.setPadding(px(18), px(12), px(18), px(12));
        reboot.setText("Перезагрузить ГУ");
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rl.setMargins(0, px(12), 0, 0);
        root.addView(reboot, rl);
        reboot.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askReboot();
            }
        });
        setContentView(scroll);
        render();
        HandInstall.answer(this, getIntent());
        if (Online.requested(this)) {
            asked = android.os.SystemClock.elapsedRealtime();
            Online.checkNow(this);
        }
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        HandInstall.answer(this, i);
        render();
    }

    private void click() {
        if (!Vehicle.supported(android.os.Build.VERSION.INCREMENTAL)) {
            status.setText("Установка недоступна. Требуется V00.05.09 (1742980640).");
            status.setVisibility(View.VISIBLE);
            button.setEnabled(false);
            hand.setVisibility(View.GONE);
            return;
        }
        if (!Online.enabled()) {
            return;
        }
        if (Online.requested(this)) {
            Online.retryNow(this);
            render();
            return;
        }
        new AlertDialog.Builder(this, 4)
                .setTitle("Запросить установку?")
                .setMessage("На сервер уйдут последние 4 цифры VIN, ключ автомобиля, сведения о прошивке и версии приложения. "
                        + "После одобрения клиент загрузит пакет данных и заменит себя на JetPatch. "
                        + "Понадобится перезагрузка ГУ. Используйте Wi-Fi. Диагностические файлы могут быть переданы по запросу администратора.")
                .setPositiveButton("Да", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        Online.request(MainActivity.this);
                        render();
                    }
                })
                .setNegativeButton("Нет", null)
                .show();
    }

    private void askReboot() {
        new AlertDialog.Builder(this, 4)
                .setTitle("Перезагрузить ГУ?")
                .setMessage("Магнитола перезагрузится.")
                .setPositiveButton("Да", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        reboot.setEnabled(false);
                        reboot.setText("Перезагружаю…");
                        final android.content.Context app = getApplicationContext();
                        new Thread(new Runnable() {
                            @Override
                            public void run() {
                                OnlineSync.rebootHeadUnit(app);
                            }
                        }, "jp-reboot").start();
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void render() {
        android.content.SharedPreferences p = Online.prefs(this);
        String number = Online.number(p);
        car.setText((number.isEmpty() ? "" : "Заявка № " + number + " · ") + vin + " (на сервер уходят только последние 4 цифры)");
        Steps[] list = Steps.of(p);
        for (int i = 0; i < steps.length; i++) {
            int s = list[i].state;
            steps[i].setText((s == Steps.DONE ? "✓  " : s == Steps.NOW ? "●  " : s == Steps.STOPPED ? "✕  " : "○  ") + list[i].text);
            steps[i].setTextColor(s == Steps.DONE ? GREEN : s == Steps.NOW ? TEXT : s == Steps.STOPPED ? RED : TEXT2);
        }
        String tip = Steps.hint(p);
        hint.setText(tip);
        hint.setVisibility(tip.isEmpty() ? View.GONE : View.VISIBLE);
        if (!Vehicle.supported(android.os.Build.VERSION.INCREMENTAL)) {
            status.setText("Установка недоступна. Требуется V00.05.09 (1742980640).");
            status.setVisibility(View.VISIBLE);
            button.setEnabled(false);
            hand.setVisibility(View.GONE);
            return;
        }
        if (!Online.enabled()) {
            status.setText("В этой сборке не указан сервер.");
            status.setVisibility(View.VISIBLE);
            button.setEnabled(false);
            return;
        }
        String t = Online.buttonText(this);
        status.setText(t.startsWith("Обновления: ") ? t.substring(12) : t);
        status.setVisibility(Online.requested(this) ? View.VISIBLE : View.GONE);
        about.setVisibility(Online.requested(this) ? View.GONE : View.VISIBLE); // the steps say it from then on
        hand.setVisibility(HandInstall.build(this) != null ? View.VISIBLE : View.GONE);
        hand.setEnabled(!HandInstall.busy);
        cancel.setVisibility(Online.loading(this) ? View.VISIBLE : View.GONE);
        button.setText(!Online.requested(this) ? "Запросить установку"
                : Online.cancelled(this) ? "Продолжить загрузку"
                : "rejected".equals(p.getString("state", "")) ? "Отправить заявку ещё раз" : "Проверить сейчас");
    }

    /** Somebody is looking at the screen and waits: the answer shows up within {@link #ASK_MS}. */
    private void ask() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - asked >= ASK_MS && Online.enabled() && Steps.waiting(Online.prefs(this))) {
            asked = now;
            Online.checkNow(this);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        shown = true;
        main.post(new Runnable() {
            @Override
            public void run() {
                if (!shown) {
                    return;
                }
                render();
                ask();
                main.postDelayed(this, 1000);
            }
        });
    }

    @Override
    protected void onPause() {
        shown = false;
        super.onPause();
    }
}
