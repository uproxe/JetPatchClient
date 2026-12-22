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
 * JetPatch installer: «Запросить установку», «Отменить загрузку» while a build is downloaded, «Перезагрузить ГУ» and, when a build does not go in, «Установить вручную». After the request is approved the JetPatch build
 * for this head unit's firmware comes from the server and replaces this app; logs are asked for from the server.
 */
public final class MainActivity extends Activity {
    private static final int BG = 0xff111418;
    private static final int CARD = 0xff1c2128;
    private static final int TEXT = 0xffeef1f4;
    private static final int TEXT2 = 0xff9aa4b0;
    private static final int PRIMARY = 0xff3fa7d6;
    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView status;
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
        TextView sub = text(16, TEXT2);
        sub.setText("Установщик JetPatch для мультимедиа Jetour Dashing. Нажмите «Запросить установку»: после одобрения "
                + "программа сама скачает и поставит JetPatch под прошивку этой магнитолы. Нужен интернет на магнитоле "
                + "(Wi-Fi от телефона).");
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sl.setMargins(0, px(8), 0, px(16));
        root.addView(sub, sl);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(CARD));
        card.setPadding(px(18), px(16), px(18), px(16));
        TextView fw = text(15, TEXT2);
        fw.setText("Прошивка: " + Build.DISPLAY);
        card.addView(fw);
        TextView vin = text(15, TEXT2);
        String masked = OnlineDevice.vinMasked(OnlineDevice.normalizeVin(OnlineDevice.sysprop(OnlineDevice.VIN_PROP)));
        vin.setText((masked.isEmpty() ? "VIN" : "VIN: " + masked) + " — на сервер уходят только последние 4 символа");
        vin.setPadding(0, px(4), 0, 0);
        card.addView(vin);
        status = text(17, TEXT);
        status.setPadding(0, px(10), 0, 0);
        card.addView(status);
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
                .setMessage("На сервер JetPatch уйдут только последние 4 символа VIN (остальные не передаются), номер прошивки "
                        + "и версия этой программы. После одобрения программа сама скачает и поставит JetPatch; если сборки "
                        + "под эту прошивку ещё нет — сама отправит системные файлы магнитолы для сборки (110–200 МБ).")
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
        if (!Online.enabled()) {
            status.setText("В этой сборке не указан сервер.");
            button.setEnabled(false);
            return;
        }
        String t = Online.buttonText(this);
        status.setText(t.startsWith("Обновления: ") ? t.substring(12) : t);
        hand.setVisibility(HandInstall.build(this) != null ? View.VISIBLE : View.GONE);
        hand.setEnabled(!HandInstall.busy);
        cancel.setVisibility(Online.loading(this) ? View.VISIBLE : View.GONE);
        button.setText(!Online.requested(this) ? "Запросить установку"
                : Online.cancelled(this) ? "Продолжить загрузку" : "Проверить сейчас");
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
