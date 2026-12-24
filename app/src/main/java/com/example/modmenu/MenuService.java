package com.example.modmenu;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Menu melayang + penjalan gesture. */
public class MenuService extends AccessibilityService {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private Context ui;
    private SharedPreferences prefs;

    private static final int GOLD = 0xFFD4AF37;
    private static final int BLACK = 0xF50B0B0B;
    private static final int DARK = 0xFF191919;
    private static final int CREAM = 0xFFF5E6B3;
    private static final int MAX_MARKERS = 10;

    /** Batas tombol pada gambar toolbar (pecahan dari tinggi). */
    private static final float[] ZONES = {0.193f, 0.345f, 0.498f, 0.650f, 0.803f, 1f};

    /** Satu langkah auto clicker: klik (to == null) atau geser. */
    private static final class Step {
        final View from, to;

        Step(View from, View to) {
            this.from = from;
            this.to = to;
        }
    }

    private final List<Step> steps = new ArrayList<>();
    private ImageView icon, toolbar, clickerToggle, scriptToggle;
    private LinearLayout menu, settingsPopup, scriptPopup;
    private EditText interval, editor;
    private boolean menuOpen, clickerOn, scriptOn, running;

    static MenuService instance;

    private JsRunner js;
    private boolean hidden;
    private LinearLayout toolbarBox;
    private TextView coords;
    private View lastMarker;

    private volatile int run = 0; // berubah tiap start/stop supaya callback lama diabaikan

    @Override
    protected void onServiceConnected() {
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        ui = new ContextThemeWrapper(this, android.R.style.Theme_Material);
        prefs = getSharedPreferences("menu", MODE_PRIVATE);
        instance = this;
        buildSettingsPopup();
        buildScriptPopup();
        buildMenu();
        buildToolbar();
        buildIcon(); // terakhir, supaya selalu di atas
        refresh();
    }

    private WindowManager.LayoutParams params(int w, int h, int x, int y) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(w, h,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.x = x;
        lp.y = y;
        return lp;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable box(int fill, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radius));
        d.setStroke(dp(1), GOLD);
        return d;
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(ui);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(box(BLACK, 14));
        card.setPadding(dp(10), dp(8), dp(10), dp(10));
        return card;
    }

    private TextView heading(String text) {
        TextView t = new TextView(ui);
        t.setText(text);
        t.setTextColor(GOLD);
        t.setTextSize(16);
        t.setTypeface(Typeface.SERIF, Typeface.BOLD);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(4), dp(8), dp(4), dp(8));
        return t;
    }

    /** Popup dengan judul yang bisa digeser dan tombol tutup. */
    private LinearLayout popup(String name) {
        LinearLayout popup = card();
        TextView title = heading(name);
        popup.addView(title);
        popup.setVisibility(View.GONE);
        WindowManager.LayoutParams lp =
                params(dp(260), WindowManager.LayoutParams.WRAP_CONTENT, dp(60), dp(130));
        popup.setTag(lp);
        draggable(title, popup, lp);
        wm.addView(popup, lp);
        return popup;
    }

    private ImageView image(int res) {
        ImageView v = new ImageView(ui);
        v.setImageResource(res);
        v.setScaleType(ImageView.ScaleType.FIT_XY);
        return v;
    }

    private void buildIcon() {
        icon = image(R.drawable.float_icon);
        WindowManager.LayoutParams lp = params(dp(72), dp(84), dp(4), dp(40));
        draggable(icon, icon, lp);
        icon.setOnClickListener(v -> {
            if (running) {
                stop();
                return;
            }
            if (hidden) hidden = false;
            else menuOpen = !menuOpen;
            refresh();
        });
        wm.addView(icon, lp);
    }

    private void buildMenu() {
        menu = new LinearLayout(ui);
        menu.setOrientation(LinearLayout.VERTICAL);
        WindowManager.LayoutParams lp = params(WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT, dp(80), dp(40));
        clickerToggle = addCard(R.drawable.card_clicker, lp, () -> clickerOn = !clickerOn);
        scriptToggle = addCard(R.drawable.card_script, lp, () -> scriptOn = !scriptOn);
        menu.addView(hideButton(), new LinearLayout.LayoutParams(dp(220), dp(44)));
        wm.addView(menu, lp);
    }

    /** Kartu menu. Gambar toggle ON ditumpuk di atas toggle OFF milik kartu. */
    private ImageView addCard(int res, WindowManager.LayoutParams lp, Runnable action) {
        float k = dp(220) / 768f; // ukuran asli kartu 768 x 332
        FrameLayout card = new FrameLayout(ui);
        card.addView(image(res), new FrameLayout.LayoutParams(dp(220), Math.round(332 * k)));
        ImageView on = image(R.drawable.toggle_on);
        FrameLayout.LayoutParams at =
                new FrameLayout.LayoutParams(Math.round(169 * k), Math.round(82 * k));
        at.leftMargin = Math.round(310 * k);
        at.topMargin = Math.round(173 * k);
        card.addView(on, at);
        draggable(card, menu, lp);
        card.setOnClickListener(v -> {
            action.run();
            refresh();
        });
        menu.addView(card);
        return on;
    }

    private void buildToolbar() {
        toolbar = image(R.drawable.toolbar);
        int width = dp(64);
        WindowManager.LayoutParams lp = params(WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT, dp(8), dp(90));
        float[] down = new float[4];
        boolean[] moved = new boolean[1];
        int[] zone = new int[1];
        toolbar.setOnTouchListener((v, e) -> {
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = e.getRawX();
                    down[1] = e.getRawY();
                    down[2] = lp.x;
                    down[3] = lp.y;
                    moved[0] = false;
                    zone[0] = 0;
                    while (zone[0] < 5 && e.getY() > ZONES[zone[0]] * v.getHeight()) zone[0]++;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - down[0];
                    float dy = e.getRawY() - down[1];
                    if (Math.abs(dx) + Math.abs(dy) > dp(8)) moved[0] = true;
                    if (moved[0] && zone[0] == 5) { // tombol geser
                        lp.x = (int) (down[2] + dx);
                        lp.y = (int) (down[3] + dy);
                        wm.updateViewLayout(toolbarBox, lp);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!moved[0]) press(zone[0]);
                    return true;
                default:
                    return false;
            }
        });
        toolbarBox = new LinearLayout(ui);
        toolbarBox.setOrientation(LinearLayout.VERTICAL);

        coords = heading("X: -\nY: -");
        coords.setTextSize(12);
        coords.setBackground(box(BLACK, 8));
        toolbarBox.addView(coords, new LinearLayout.LayoutParams(dp(76),
                LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams image =
                new LinearLayout.LayoutParams(width, Math.round(width * 1523f / 360f));
        image.setMargins(dp(6), 0, dp(6), 0);
        toolbarBox.addView(toolbar, image);
        toolbarBox.addView(hideButton(), new LinearLayout.LayoutParams(dp(76), dp(40)));
        wm.addView(toolbarBox, lp);
    }

    private Button hideButton() {
        return button("Hide", v -> {
            hidden = true;
            refresh();
        });
    }

    private void press(int zone) {
        switch (zone) {
            case 0: startClicker(); break;
            case 1: addStep(false); break;
            case 2: addStep(true); break;
            case 3: removeStep(); break;
            case 4:
                settingsPopup.setVisibility(settingsPopup.getVisibility() == View.VISIBLE
                        ? View.GONE : View.VISIBLE);
                setTyping(false);
                break;
            default: // ketuk tombol geser = tutup toolbar
                clickerOn = false;
                refresh();
        }
    }

    private void buildSettingsPopup() {
        settingsPopup = popup("PENGATURAN");
        TextView label = heading("Jeda antar langkah (ms)");
        label.setTextSize(13);
        settingsPopup.addView(label);
        interval = field(prefs.getString("interval", "500"), "500");
        interval.setInputType(InputType.TYPE_CLASS_NUMBER);
        add(settingsPopup, interval);
        add(settingsPopup, button("Tutup", v -> {
            setTyping(false);
            settingsPopup.setVisibility(View.GONE);
            prefs.edit().putString("interval", interval.getText().toString()).apply();
        }));
    }

    private void buildScriptPopup() {
        scriptPopup = popup("SCRIPT");

        add(scriptPopup, button("Pilih File", v -> pickFile()));

        editor = field(prefs.getString("script_js",
                "// Ganti angka X dan Y sesuai kotak koordinat\n"
                        + "for (let i = 1; i <= 5; i++) {\n"
                        + "  tap(540, 1200);   // ketuk\n"
                        + "  sleep(500);       // tunggu 0,5 detik\n"
                        + "}"), "Tulis JavaScript di sini");
        editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editor.setTypeface(Typeface.MONOSPACE);
        editor.setGravity(Gravity.TOP);
        editor.setMinLines(6);
        editor.setMaxLines(10);
        add(scriptPopup, editor);

        add(scriptPopup, button("Jalankan", v -> runEditor()));
        add(scriptPopup, button("Tutup", v -> {
            scriptOn = false;
            refresh();
        }));
        add(scriptPopup, hideButton());
    }

    private void pickFile() {
        setTyping(false);
        menuOpen = false;
        scriptOn = false;
        refresh(); // supaya popup tidak menutupi pemilih file
        startActivity(new Intent(this, PickActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /** Dipanggil PickActivity. text == null berarti batal atau gagal. */
    void picked(String text) {
        if (text != null) {
            editor.setText(text);
            prefs.edit().putString("script_js", text).apply();
        }
        hidden = false;
        menuOpen = true;
        scriptOn = true;
        refresh();
    }

    private void runEditor() {
        String source = editor.getText().toString();
        prefs.edit().putString("script_js", source).apply();
        int id = begin();
        handler.postDelayed(() -> {
            if (id != run) return;
            try {
                js = new JsRunner(this, source, host(id));
            } catch (RuntimeException e) {
                stop();
                toast("WebView tidak tersedia: " + e.getMessage());
            }
        }, 500);
    }

    /** Fungsi host dipanggil dari thread milik WebView, bukan thread utama. */
    private JsRunner.Host host(int id) {
        return new JsRunner.Host() {
            @Override
            public boolean gesture(int x1, int y1, int x2, int y2, int ms) {
                if (id != run) return false;
                CountDownLatch done = new CountDownLatch(1);
                boolean[] ok = new boolean[1];
                int duration = Math.min(Math.max(ms, 1), 60000);
                handler.post(() -> {
                    if (id != run) {
                        done.countDown();
                        return;
                    }
                    Path path = new Path();
                    path.moveTo(Math.max(x1, 0), Math.max(y1, 0));
                    if (x1 != x2 || y1 != y2) path.lineTo(Math.max(x2, 0), Math.max(y2, 0));
                    GestureDescription g = new GestureDescription.Builder()
                            .addStroke(new GestureDescription.StrokeDescription(path, 0, duration))
                            .build();
                    boolean sent = dispatchGesture(g, new GestureResultCallback() {
                        @Override
                        public void onCompleted(GestureDescription d) {
                            ok[0] = true;
                            done.countDown();
                        }

                        @Override
                        public void onCancelled(GestureDescription d) {
                            done.countDown();
                        }
                    }, null);
                    if (!sent) done.countDown();
                });
                try {
                    if (!done.await(duration + 2000L, TimeUnit.MILLISECONDS)) return false;
                } catch (InterruptedException e) {
                    return false;
                }
                return ok[0] && pause(20);
            }

            @Override
            public boolean pause(int ms) {
                long left = Math.max(ms, 0);
                try {
                    while (left > 0 && id == run) {
                        long slice = Math.min(left, 50);
                        Thread.sleep(slice);
                        left -= slice;
                    }
                } catch (InterruptedException e) {
                    return false;
                }
                return id == run;
            }

            @Override
            public void log(String message) {
                handler.post(() -> {
                    if (id == run) toast(message);
                });
            }

            @Override
            public void finished(String error) {
                handler.post(() -> {
                    if (id != run) return;
                    stop();
                    if (error.isEmpty()) toast("Script selesai");
                    else if (error.contains("STOP")) toast("Dihentikan: gesture gagal");
                    else toast(error);
                });
            }
        };
    }

    /** Masuk ke keadaan berjalan dan mengembalikan nomor run yang baru. */
    private int begin() {
        running = true;
        refresh();
        setMarkersTouchable(false);
        toast("Ketuk ikon menu untuk STOP");
        return ++run;
    }

    private EditText field(String text, String hint) {
        EditText field = new EditText(ui);
        field.setText(text);
        field.setHint(hint);
        field.setTextSize(14);
        field.setTextColor(CREAM);
        field.setHintTextColor(0x88D4AF37);
        field.setBackground(box(DARK, 8));
        field.setPadding(dp(10), dp(8), dp(10), dp(8));
        typable(field);
        return field;
    }

    private void add(LinearLayout parent, View child) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        parent.addView(child, lp);
    }

    private static void visible(View v, boolean show) {
        v.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    /** Menyamakan semua window dengan keadaan menu. */
    private void refresh() {
        visible(menu, menuOpen && !running && !hidden);
        visible(clickerToggle, clickerOn);
        visible(scriptToggle, scriptOn);
        visible(toolbarBox, clickerOn && !running && !hidden);
        visible(scriptPopup, scriptOn && !running && !hidden);
        if (!clickerOn || running || hidden) visible(settingsPopup, false);
        for (Step s : steps) {
            visible(s.from, clickerOn && !hidden);
            if (s.to != null) visible(s.to, clickerOn && !hidden);
        }
        setTyping(false);
    }

    private int markerCount() {
        int n = 0;
        for (Step s : steps) n += s.to == null ? 1 : 2;
        return n;
    }

    private boolean isMarker(View v) {
        for (Step s : steps) {
            if (s.from == v || s.to == v) return true;
        }
        return false;
    }

    private void addStep(boolean swipe) {
        if (markerCount() + (swipe ? 2 : 1) > MAX_MARKERS) {
            toast("Maksimal " + MAX_MARKERS + " penanda");
            return;
        }
        int n = steps.size() + 1;
        int x = dp(90 + ((n - 1) % 4) * 60);
        int y = dp(200 + ((n - 1) / 4) * 70);
        if (swipe) {
            steps.add(new Step(marker(n + "", false, x, y),
                    marker(n + "\u203A", false, x, y + dp(110))));
        } else {
            steps.add(new Step(marker(n + "", true, x, y), null));
        }
    }

    private View marker(String label, boolean click, int x, int y) {
        int[] numbered = {R.drawable.marker_1, R.drawable.marker_2, R.drawable.marker_3};
        int n = steps.size();
        boolean hasImage = click && n < numbered.length;
        FrameLayout marker = new FrameLayout(ui);
        marker.addView(image(hasImage ? numbered[n] : R.drawable.marker_ring));
        if (!hasImage) marker.addView(heading(label), new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
        WindowManager.LayoutParams lp = params(dp(52), dp(52), x, y);
        marker.setTag(lp);
        draggable(marker, marker, lp);
        wm.addView(marker, lp);
        return marker;
    }

    private void removeStep() {
        if (steps.isEmpty()) return;
        Step s = steps.remove(steps.size() - 1);
        if (lastMarker != null && (lastMarker == s.from || lastMarker == s.to)) {
            lastMarker = null;
            coords.setText("X: -\nY: -");
        }
        wm.removeView(s.from);
        if (s.to != null) wm.removeView(s.to);
    }

    private void setMarkersTouchable(boolean touchable) {
        for (Step s : steps) {
            for (View v : new View[]{s.from, s.to}) {
                if (v == null) continue;
                WindowManager.LayoutParams lp = (WindowManager.LayoutParams) v.getTag();
                if (touchable) lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                else lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                wm.updateViewLayout(v, lp);
            }
        }
    }

    private Button button(String text, View.OnClickListener action) {
        Button b = new Button(ui);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(GOLD);
        b.setTypeface(Typeface.SERIF, Typeface.BOLD);
        b.setBackground(box(DARK, 10));
        b.setOnClickListener(action);
        return b;
    }

    /** Window hanya menerima fokus saat mengetik, supaya aplikasi di belakang tetap normal. */
    private void typable(EditText field) {
        field.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) setTyping(true);
            return false;
        });
    }

    private void setTyping(boolean typing) {
        for (View popup : new View[]{settingsPopup, scriptPopup}) {
            WindowManager.LayoutParams lp = (WindowManager.LayoutParams) popup.getTag();
            if (typing && popup.getVisibility() == View.VISIBLE) {
                lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            } else {
                InputMethodManager imm =
                        (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                imm.hideSoftInputFromWindow(popup.getWindowToken(), 0);
                lp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            }
            wm.updateViewLayout(popup, lp);
        }
    }

    private void draggable(View handle, View window, WindowManager.LayoutParams lp) {
        float[] down = new float[4];
        boolean[] moved = new boolean[1];
        handle.setOnTouchListener((v, e) -> {
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = e.getRawX();
                    down[1] = e.getRawY();
                    down[2] = lp.x;
                    down[3] = lp.y;
                    moved[0] = false;
                    if (isMarker(window)) showPosition(window);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - down[0];
                    float dy = e.getRawY() - down[1];
                    if (Math.abs(dx) + Math.abs(dy) > dp(8)) moved[0] = true;
                    if (moved[0]) {
                        lp.x = (int) (down[2] + dx);
                        lp.y = (int) (down[3] + dy);
                        wm.updateViewLayout(window, lp);
                        if (isMarker(window)) window.post(() -> showPosition(window));
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!moved[0]) v.performClick();
                    return true;
                default:
                    return false;
            }
        });
    }

    private String center(View v) {
        int[] xy = new int[2];
        v.getLocationOnScreen(xy);
        return Math.max(xy[0] + v.getWidth() / 2, 0) + ", "
                + Math.max(xy[1] + v.getHeight() / 2, 0);
    }

    /** Menampilkan posisi penanda yang terakhir disentuh di atas toolbar. */
    private void showPosition(View marker) {
        lastMarker = marker;
        for (int i = 0; i < steps.size(); i++) {
            Step step = steps.get(i);
            if (step.from != marker && step.to != marker) continue;
            String name = "Titik " + (i + 1);
            if (step.to != null) name += step.from == marker ? " awal" : " akhir";
            int[] xy = new int[2];
            marker.getLocationOnScreen(xy);
            coords.setText(name + "\nX: " + (xy[0] + marker.getWidth() / 2)
                    + "\nY: " + (xy[1] + marker.getHeight() / 2));
        }
    }

    private void startClicker() {
        int ms;
        try {
            ms = Integer.parseInt(interval.getText().toString());
        } catch (NumberFormatException e) {
            toast("Isi jeda lewat tombol pengaturan");
            return;
        }
        if (steps.isEmpty()) {
            toast("Tambah penanda dulu dengan tombol + atau geser");
            return;
        }
        StringBuilder source = new StringBuilder("Loop {\n");
        for (Step s : steps) {
            if (s.to == null) source.append("Click ").append(center(s.from));
            else source.append("MouseClickDrag, left, ").append(center(s.from))
                    .append(", ").append(center(s.to));
            source.append("\nSleep ").append(Math.max(ms, 20)).append('\n');
        }
        start(source.append('}').toString());
    }

    private void start(String source) {
        Script script;
        try {
            script = Script.parse(source);
        } catch (IllegalArgumentException e) {
            toast(e.getMessage());
            return;
        }
        prefs.edit()
                .putString("interval", interval.getText().toString())
                .apply();
        int id = begin();
        handler.postDelayed(() -> step(script, id), 500);
    }

    private void stop() {
        if (!running) return;
        running = false;
        run++;
        handler.removeCallbacksAndMessages(null);
        if (js != null) {
            js.destroy();
            js = null;
        }
        setMarkersTouchable(true);
        refresh();
    }

    private void step(Script script, int id) {
        if (id != run) return;
        Script.Cmd c = script.next();
        if (c == null) {
            stop();
            toast("Script selesai");
            return;
        }
        if (c.op.equals("wait")) {
            handler.postDelayed(() -> step(script, id), Math.max(c.a[0], 1));
            return;
        }

        Path path = new Path();
        path.moveTo(c.a[0], c.a[1]);
        int duration = 30;
        if (c.op.equals("hold")) {
            duration = c.a[2];
        } else if (c.op.equals("swipe")) {
            path.lineTo(c.a[2], c.a[3]);
            duration = c.a[4];
        }

        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, duration))
                .build();
        boolean sent = dispatchGesture(gesture, new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription g) {
                handler.postDelayed(() -> step(script, id), 20);
            }

            @Override
            public void onCancelled(GestureDescription g) {
                if (id != run) return;
                stop();
                toast("Dihentikan: gesture dibatalkan");
            }
        }, null);
        if (!sent) {
            stop();
            toast("Gesture gagal dikirim");
        }
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // tidak membaca isi layar
    }

    @Override
    public void onInterrupt() {
        if (icon != null) stop();
    }

    @Override
    public void onDestroy() {
        instance = null;
        if (js != null) js.destroy();
        js = null;
        run++;
        handler.removeCallbacksAndMessages(null);
        for (View v : new View[]{icon, menu, toolbarBox, settingsPopup, scriptPopup}) {
            if (v != null) wm.removeView(v);
        }
        while (!steps.isEmpty()) removeStep();
        super.onDestroy();
    }
}
