package net.cactusnett.privategallery;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.InputType;
import android.content.SharedPreferences;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;
import android.widget.SeekBar;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.view.ViewTreeObserver;
import java.io.File;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Original Persian RTL vault UI: local encryption, no network SDK or biometric dependency. */
public final class VaultActivity extends Activity {
    private static final int PICK_JPEG = 10, EXPORT_JPEG = 11;
    private static final int BACKGROUND = 0xfffaf9fc, PANEL = 0xffffffff;
    private static final int PURPLE = 0xff7838f5;
    private static final int TEXT = 0xff24202f, MUTED = 0xff716c80;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private VaultStore vault;
    private FrameLayout frame;
    private LinearLayout content;
    private String selected;
    private int accent = PURPLE;
    private int screenToken;
    private boolean busy;
    private boolean videoTab;
    private boolean selectionMode;
    private String currentAlbum;
    private VideoView playingVideo;
    private int screen; // 0 login, 1 gallery, 2 image, 3 settings
    private int visibleCount = 24;
    private final Set<String> marked = new HashSet<>();
    private boolean externalPicker;
    private long pickerStartedAt;
    private boolean foreground = true;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setStatusBarColor(PURPLE);
        getWindow().setNavigationBarColor(BACKGROUND);
        vault = new VaultStore(this);
        frame = new FrameLayout(this);
        frame.setBackground(background());
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        content.setPadding(dp(18), dp(42), dp(18), dp(96));
        scroll.addView(content);
        frame.addView(scroll);
        setContentView(frame);
        showSplash();
        main.postDelayed(this::loginScreen, 1350);
    }

    private int dp(float n) { return (int) (getResources().getDisplayMetrics().density * n + 0.5f); }
    private GradientDrawable background() {
        return new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xffffffff, BACKGROUND, 0xfff4f1fc});
    }
    private GradientDrawable surface(int color, int border, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color); drawable.setCornerRadius(dp(radius));
        drawable.setStroke(dp(1), border);
        return drawable;
    }
    private GradientDrawable neon() {
        GradientDrawable drawable = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{accent, 0xff8e54fc});
        drawable.setCornerRadius(dp(18));
        return drawable;
    }
    private void reset() { stopVideo(); screenToken++; selected = null; content.removeAllViews(); frame.removeViews(1, frame.getChildCount() - 1); }
    private TextView text(String value, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value); t.setTextSize(size); t.setTextColor(color);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }
    private void addText(LinearLayout parent, String value, int size, int color, boolean bold, int top) {
        TextView t = text(value, size, color, bold);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(top); parent.addView(t, lp);
    }
    private LinearLayout card(LinearLayout parent, int margin) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(18), dp(16), dp(18), dp(16));
        panel.setBackground(surface(0xffffffff, 0xffe8e2f0, 22));
        panel.setElevation(dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(margin); parent.addView(panel, lp);
        return panel;
    }
    private Button action(LinearLayout parent, String title, Runnable click, boolean primary) {
        Button button = new Button(this);
        button.setText(title); button.setAllCaps(false);
        button.setTextSize(16); button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setTextColor(primary ? 0xffffffff : TEXT);
        button.setBackground(primary ? neon() : surface(PANEL, 0xffded4eb, 16));
        button.setPadding(dp(14), dp(8), dp(14), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(54));
        lp.topMargin = dp(12); parent.addView(button, lp);
        button.setOnClickListener(v -> { if (!busy) click.run(); });
        return button;
    }
    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }
    private void doWork(Work work, Runnable success) {
        if (busy) return;
        busy = true;
        worker.execute(() -> {
            try {
                work.run();
                main.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    busy = false;
                    if (!foreground && !externalPicker) { vault.lock(); loginScreen(); return; }
                    success.run();
                });
            } catch (Exception e) {
                main.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    busy = false;
                    if (!foreground && !externalPicker) { vault.lock(); loginScreen(); return; }
                    toast("عملیات ناموفق: " + e.getMessage());
                });
            }
        });
    }
    private interface Work { void run() throws Exception; }

    private void stopVideo() {
        if (playingVideo != null) { playingVideo.stopPlayback(); playingVideo = null; }
        if (vault != null) vault.clearPlayback();
    }

    private void showSplash() {
        reset(); content.setGravity(Gravity.CENTER);
        addText(content, "✦", 64, accent, true, 100);
        addText(content, "گالری مخفی", 36, TEXT, true, 10);
        addText(content, "حریم خصوصی، به سبک خودت", 17, MUTED, false, 10);
        LinearLayout credit = card(content, 54);
        addText(credit, "ساخته شده توسط @CACTUSNETT", 16, TEXT, true, 0);
    }

    private void loginScreen() {
        if (isFinishing() || isDestroyed()) return;
        reset(); screen = 0; content.setGravity(Gravity.TOP);
        addText(content, "✦  گالری مخفی", 30, TEXT, true, 34);
        addText(content, "فضای امن و رمزگذاری‌شدهٔ شما", 16, MUTED, false, 5);
        LinearLayout panel = card(content, 50);
        addText(panel, vault.isInitialized() ? "خوش برگشتی" : "شروع یک فضای خصوصی", 25, TEXT, true, 0);
        final boolean pinVault;
        try { pinVault = vault.isPinVault(); }
        catch (Exception e) { toast("اطلاعات رمز قابل خواندن نیست"); return; }
        addText(panel, pinVault ? "پین ۴ رقمی را وارد کن" : "رمز قدیمی گالری را وارد کن",
                17, TEXT, true, 12);
        if (!vault.isInitialized()) addText(panel,
                "پین کوتاه است. فقط روی دستگاه خودت تست کن؛ حذف برنامه یا از دست رفتن کلید دستگاه، عکس‌های رمزگذاری‌شده را غیرقابل‌بازیابی می‌کند.",
                15, MUTED, false, 10);
        EditText password = pinInput(pinVault, "پین ۴ رقمی", panel);
        EditText confirmation = !vault.isInitialized() ? pinInput(true, "تکرار پین", panel) : null;
        if (pinVault) {
            password.setVisibility(View.GONE);
            if (confirmation != null) confirmation.setVisibility(View.GONE);
            addPinPad(panel, password, confirmation);
        }
        action(panel, vault.isInitialized() ? "باز کردن گالری ←" : "ساخت گالری ←", () -> {
            SharedPreferences prefs = getPreferences(MODE_PRIVATE);
            long remaining = prefs.getLong("pin_locked_until", 0) - System.currentTimeMillis();
            if (pinVault && remaining > 0) {
                toast("چند تلاش ناموفق؛ " + ((remaining / 1000) + 1) + " ثانیه صبر کن");
                return;
            }
            char[] chars = password.getText().toString().toCharArray();
            password.setText("");
            if (pinVault && (chars.length != 4 || !new String(chars).matches("[0-9]{4}"))) {
                Arrays.fill(chars, '\0'); toast("پین باید دقیقاً ۴ رقم باشد"); return;
            }
            if (chars.length == 0) { toast("رمز را وارد کن"); return; }
            if (confirmation != null) {
                char[] repeat = confirmation.getText().toString().toCharArray();
                confirmation.setText("");
                boolean matches = Arrays.equals(chars, repeat);
                Arrays.fill(repeat, '\0');
                if (!matches) { Arrays.fill(chars, '\0'); toast("پین‌ها یکسان نیستند"); return; }
            }
            doWork(() -> {
                try {
                    if (vault.isInitialized()) {
                        if (!vault.unlock(chars)) {
                            if (pinVault) {
                                int failures = prefs.getInt("pin_failures", 0) + 1;
                                long until = failures >= 5 ? System.currentTimeMillis() +
                                        Math.min(3600_000L, 30_000L * (1L << Math.min(7, failures - 5))) : 0;
                                prefs.edit().putInt("pin_failures", failures)
                                        .putLong("pin_locked_until", until).commit();
                            }
                            throw new IllegalArgumentException("پین یا رمز نادرست است");
                        }
                        prefs.edit().remove("pin_failures").remove("pin_locked_until").commit();
                    } else vault.create(chars);
                } finally { Arrays.fill(chars, '\0'); }
            }, this::galleryScreen);
        }, true);
        addText(content, "بدون اینترنت  •  بدون اثر انگشت  •  بدون تبلیغات", 14, MUTED, false, 40);
    }

    private void addPinPad(LinearLayout panel, EditText pin, EditText repeat) {
        TextView status = text("○   ○   ○   ○", 27, PURPLE, true);
        status.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams dots = new LinearLayout.LayoutParams(-1, dp(60));
        dots.topMargin = dp(18); panel.addView(status, dots);
        TextView instruction = text(repeat == null ? "پین را وارد کنید" : "پین جدید را وارد کنید", 15, MUTED, false);
        instruction.setGravity(Gravity.CENTER); panel.addView(instruction);
        final int[][] digits = {{1, 2, 3}, {4, 5, 6}, {7, 8, 9}, {-1, 0, -2}};
        for (int[] row : digits) {
            LinearLayout line = new LinearLayout(this);
            line.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            line.setGravity(Gravity.CENTER);
            panel.addView(line);
            for (int digit : row) {
                TextView key = text(digit == -1 ? "" : digit == -2 ? "⌫" : String.valueOf(digit), 25, TEXT, false);
                key.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(0, dp(68), 1);
                kp.setMargins(dp(5), dp(5), dp(5), dp(5)); line.addView(key, kp);
                if (digit != -1) key.setBackground(surface(0xffffffff, 0xffd3c3e9, 55));
                key.setOnClickListener(v -> {
                    EditText active = repeat != null && pin.length() == 4 ? repeat : pin;
                    if (digit == -2) {
                        if (repeat != null && repeat.length() > 0) active = repeat;
                        else active = pin;
                        if (active.length() > 0) active.setText(active.getText().subSequence(0, active.length() - 1));
                    } else if (digit >= 0 && active.length() < 4) active.append(String.valueOf(digit));
                    int count = active.length();
                    StringBuilder circles = new StringBuilder();
                    for (int n = 0; n < 4; n++) circles.append(n < count ? "●  " : "○  ");
                    status.setText(circles.toString());
                    instruction.setText(repeat != null && pin.length() == 4 ? "پین را تکرار کنید" : "پین را وارد کنید");
                });
            }
        }
    }

    private EditText pinInput(boolean pin, String hint, LinearLayout panel) {
        EditText field = new EditText(this);
        field.setHint(hint); field.setSingleLine(true);
        field.setTextColor(TEXT); field.setHintTextColor(MUTED);
        field.setTextSize(22); field.setGravity(Gravity.CENTER);
        field.setBackground(surface(0xfff5f1fc, 0xffc5b5e7, 14));
        field.setPadding(dp(16), 0, dp(16), 0);
        field.setInputType(pin ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        if (pin) field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(62));
        lp.topMargin = dp(18); panel.addView(field, lp);
        return field;
    }

    private void galleryScreen() {
        reset(); screen = 1; content.setGravity(Gravity.TOP);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        content.addView(top, new LinearLayout.LayoutParams(-1, dp(65)));
        TextView heading = text("گالری مخفی", 23, 0xffffffff, true);
        top.addView(heading, new LinearLayout.LayoutParams(0, -1, 1));
        top.setBackground(surface(PURPLE, PURPLE, 18));
        top.setPadding(dp(14), 0, dp(8), 0);
        TextView settings = text("⚙", 32, 0xffffffff, true);
        settings.setGravity(Gravity.CENTER);
        top.addView(settings, new LinearLayout.LayoutParams(dp(52), -1));
        settings.setOnClickListener(v -> settingsScreen());



        LinearLayout tabs = new LinearLayout(this);
        tabs.setBackground(surface(PURPLE, PURPLE, 22));
        tabs.setPadding(dp(4), dp(4), dp(4), dp(4));
        LinearLayout.LayoutParams tabsLp = new LinearLayout.LayoutParams(-1, dp(55));
        tabsLp.topMargin = dp(12); content.addView(tabs, tabsLp);
        for (boolean videos : new boolean[]{false, true}) {
            TextView tab = text(videos ? "ویدیوها" : "تصاویر", 17,
                    videoTab == videos ? PURPLE : 0xffffffff, true);
            tab.setGravity(Gravity.CENTER);
            if (videoTab == videos) tab.setBackground(surface(0xffffffff, 0xffffffff, 18));
            tabs.addView(tab, new LinearLayout.LayoutParams(0, -1, 1));
            tab.setOnClickListener(v -> { videoTab = videos; galleryScreen(); });
        }
        LinearLayout albumRow = new LinearLayout(this);
        albumRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams albumLp = new LinearLayout.LayoutParams(-1, dp(58));
        albumLp.topMargin = dp(8); content.addView(albumRow, albumLp);
        String albumLabel = "فایل‌های اصلی";
        if (currentAlbum != null) try { albumLabel = vault.albumName(currentAlbum); }
        catch (Exception ignored) { currentAlbum = null; }
        TextView albumButton = text("⌄  " + albumLabel, 17, PURPLE, true);
        albumRow.addView(albumButton, new LinearLayout.LayoutParams(0, -1, 1));
        albumButton.setOnClickListener(v -> chooseAlbum());
        TextView selection = text("☑", 27, PURPLE, true);
        selection.setGravity(Gravity.CENTER);
        albumRow.addView(selection, new LinearLayout.LayoutParams(dp(50), -1));
        selection.setOnClickListener(v -> { selectionMode = !selectionMode; marked.clear(); galleryScreen(); });
        List<String> ids = vault.list(currentAlbum, videoTab);
        addText(content, (videoTab ? "ویدئوهای من" : "تصاویر من") + "   •   " + ids.size(), 20, TEXT, true, 27);
        if (selectionMode && !ids.isEmpty()) addText(content, "فایل‌ها را انتخاب کنید • نگه‌داشتن برای انتخاب", 14, PURPLE, false, 5);
        if (!marked.isEmpty()) {
            action(content, marked.size() + " انتخاب شده • انتقال به آلبوم", () -> {
                List<String> choices = new ArrayList<>(); choices.add("همهٔ فایل‌ها");
                List<String> albumIds = vault.albums();
                for (String album : albumIds) {
                    try { choices.add(vault.albumName(album)); } catch (Exception e) { choices.add("آلبوم آسیب‌دیده"); }
                }
                new AlertDialog.Builder(this).setTitle("انتقال فایل‌ها به")
                    .setItems(choices.toArray(new String[0]), (d, which) -> {
                        String target = which == 0 ? null : albumIds.get(which - 1);
                        List<String> moving = new ArrayList<>(marked);
                        doWork(() -> { for (String id : moving) vault.move(currentAlbum, id, target); },
                            () -> { marked.clear(); galleryScreen(); });
                    }).show();
            }, false);
            action(content, marked.size() + " انتخاب شده • حذف گروهی", () ->
                new AlertDialog.Builder(this).setMessage("فایل‌های انتخاب‌شده برای همیشه حذف شوند؟")
                    .setNegativeButton("انصراف", null)
                    .setPositiveButton("حذف", (d, w) -> {
                        List<String> deleting = new ArrayList<>(marked);
                        doWork(() -> { for (String id : deleting) vault.deleteMedia(currentAlbum, id); },
                            () -> { marked.clear(); galleryScreen(); });
                    }).show(), false);
        }
            if (ids.isEmpty()) {
                LinearLayout empty = card(content, 20);
                addText(empty, "✧  اینجا هنوز خالی است", 22, TEXT, true, 8);
                addText(empty, "با دکمهٔ + اولین فایل را به گاوصندوق اضافه کن.", 15, MUTED, false, 12);
            } else {
                int shown = Math.min(visibleCount, ids.size());
                for (int row = 0; row < shown; row += 3) {
                    LinearLayout line = new LinearLayout(this);
                    LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(-1, dp(122));
                    lineLp.topMargin = dp(12); content.addView(line, lineLp);
                    for (int col = row; col < Math.min(row + 3, shown); col++) {
                        String id = ids.get(col);
                        FrameLayout tile = new FrameLayout(this);
                        tile.setBackground(surface(0xffe9e5f1, 0xffeee8f5, 10));
                        tile.setClipToOutline(true);
                        LinearLayout.LayoutParams tileLp = new LinearLayout.LayoutParams(0, -1, 1);
                        tileLp.setMargins(dp(4), 0, dp(4), 0);
                        line.addView(tile, tileLp);
                        ImageView preview = new ImageView(this);
                        preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
                        tile.addView(preview, new FrameLayout.LayoutParams(-1, -1));
                        TextView label = text(marked.contains(id) ? "✓" : (videoTab ? "▶  ویدئو" : ""), 13, 0xffffffff, true);
                        label.setPadding(dp(8), dp(4), dp(8), dp(4));
                        label.setBackgroundColor(0x88351961);
                        label.setVisibility(videoTab || marked.contains(id) ? View.VISIBLE : View.GONE);
                        FrameLayout.LayoutParams badge = new FrameLayout.LayoutParams(-1, dp(25), Gravity.BOTTOM);
                        tile.addView(label, badge);
                        if (marked.contains(id)) tile.setBackground(surface(0xffe8dcff, accent, 10));
                        tile.setOnLongClickListener(v -> {
                            selectionMode = true;
                            if (marked.contains(id)) marked.remove(id); else marked.add(id);
                            galleryScreen(); return true;
                        });
                        tile.setOnClickListener(v -> {
                            if (!selectionMode) { if (videoTab) videoScreen(id); else imageScreen(id); }
                            else { if (marked.contains(id)) marked.remove(id); else marked.add(id); galleryScreen(); }
                        });
                        int token = screenToken;
                        String albumForPreview = currentAlbum;
                        worker.execute(() -> {
                            try {
                                Bitmap bitmap = videoTab ? vault.videoThumbnail(albumForPreview, id) : vault.image(albumForPreview, id, 380);
                                main.post(() -> { if (!isDestroyed() && token == screenToken) preview.setImageBitmap(bitmap); });
                            } catch (Exception ignored) { /* Missing preview does not prevent playback or deletion. */ }
                        });
                    }
                }
                if (ids.size() > shown) action(content, "نمایش فایل‌های بیشتر", () -> {
                    visibleCount += 24; galleryScreen();
                }, false);
            }
        TextView add = text("+", 40, 0xffffffff, false);
        add.setGravity(Gravity.CENTER);
        add.setBackground(neon()); add.setElevation(dp(12));
        FrameLayout.LayoutParams floating = new FrameLayout.LayoutParams(dp(68), dp(68), Gravity.BOTTOM | Gravity.LEFT);
        floating.setMargins(dp(22), 0, 0, dp(25)); frame.addView(add, floating);
        add.setOnClickListener(v -> addMenu());
    }

    private void chooseAlbum() {
        List<String> albums = vault.albums();
        List<String> titles = new ArrayList<>(); titles.add("فایل‌های اصلی");
        for (String id : albums) try { titles.add(vault.albumName(id)); }
        catch (Exception e) { titles.add("آلبوم آسیب‌دیده"); }
        titles.add("＋ ساخت آلبوم تازه");
        new AlertDialog.Builder(this).setTitle("آلبوم‌ها")
            .setItems(titles.toArray(new String[0]), (dialog, index) -> {
                if (index == titles.size() - 1) createAlbumDialog();
                else { currentAlbum = index == 0 ? null : albums.get(index - 1);
                    marked.clear(); selectionMode = false; galleryScreen(); }
            }).show();
    }

    private void createAlbumDialog() {
        EditText input = new EditText(this); input.setHint("نام آلبوم");
        new AlertDialog.Builder(this).setTitle("ساخت پوشه").setView(input)
            .setNegativeButton("انصراف", null)
            .setPositiveButton("ساخت", (dialog, which) -> doWork(() -> {
                currentAlbum = vault.createAlbum(input.getText().toString());
            }, () -> { marked.clear(); galleryScreen(); })).show();
    }

    private void addMenu() {
        new AlertDialog.Builder(this).setTitle("به گالری مخفی اضافه کنید")
            .setItems(new String[]{"▣  افزودن عکس", "▶  افزودن ویدئو", "▣  ساخت پوشه"},
                (dialog, which) -> {
                    if (which == 2) createAlbumDialog();
                    else { videoTab = which == 1; pickImages(); }
                }).show();
    }

    private void pickImages() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.setType(videoTab ? "video/mp4" : "image/jpeg");
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        externalPicker = true; pickerStartedAt = System.currentTimeMillis();
        startActivityForResult(pick, PICK_JPEG);
    }

    private void imageScreen(String id) {
        reset(); screen = 2; selected = id;
        addText(content, "نمایش امن عکس", 23, TEXT, true, 18);
        LinearLayout panel = card(content, 26);
        ImageView image = new ImageView(this);
        image.setAdjustViewBounds(true); image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        panel.addView(image, new LinearLayout.LayoutParams(-1, dp(370)));
        int token = screenToken;
        worker.execute(() -> {
            try {
                Bitmap bitmap = vault.image(currentAlbum, id, 2048);
                main.post(() -> { if (!isDestroyed() && token == screenToken) image.setImageBitmap(bitmap); });
            } catch (Exception e) { main.post(() -> toast("عکس قابل نمایش نیست")); }
        });
        action(content, "ذخیرهٔ نسخهٔ بدون رمز در گوشی", () -> {
            Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            create.setType("image/jpeg"); create.addCategory(Intent.CATEGORY_OPENABLE);
            create.putExtra(Intent.EXTRA_TITLE, "gallery-photo.jpg");
            externalPicker = true; pickerStartedAt = System.currentTimeMillis();
            startActivityForResult(create, EXPORT_JPEG);
        }, true);
        action(content, "حذف قطعی عکس", () -> new AlertDialog.Builder(this)
                .setMessage("این عکس برای همیشه حذف شود؟")
                .setNegativeButton("انصراف", null)
                .setPositiveButton("حذف", (d, w) -> doWork(() -> vault.deleteMedia(currentAlbum, id), this::galleryScreen)).show(), false);
        action(content, "← بازگشت به گالری", this::galleryScreen, false);
    }

    private String clock(int ms) {
        int seconds = Math.max(0, ms / 1000);
        return String.format(java.util.Locale.US, "%02d:%02d", seconds / 60, seconds % 60);
    }

    private void videoScreen(String id) {
        reset(); screen = 2; selected = id;
        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(0xff000000);
        frame.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
        VideoView player = new VideoView(this); playingVideo = player;
        FrameLayout.LayoutParams videoLp = new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER);
        overlay.addView(player, videoLp);
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(18), dp(12), dp(18), dp(30));
        controls.setBackgroundColor(0x88000000);
        FrameLayout.LayoutParams bottom = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        overlay.addView(controls, bottom);
        TextView exit = text("←  بازگشت به گالری", 18, 0xffffffff, true);
        exit.setPadding(dp(18), dp(24), dp(10), dp(14));
        exit.setBackgroundColor(0x77000000);
        overlay.addView(exit, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        exit.setOnClickListener(v -> galleryScreen());
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER); controls.addView(actions);
        TextView backward = playerControl("↶ ۱۰", actions);
        TextView toggle = playerControl("▶", actions);
        TextView forward = playerControl("۱۰ ↷", actions);
        TextView menu = playerControl("⋮", actions);
        SeekBar seek = new SeekBar(this); controls.addView(seek);
        TextView time = text("00:00 / 00:00", 14, 0xffffffff, false);
        time.setGravity(Gravity.CENTER); controls.addView(time);
        backward.setOnClickListener(v -> player.seekTo(Math.max(0, player.getCurrentPosition() - 10_000)));
        forward.setOnClickListener(v -> player.seekTo(Math.min(player.getDuration(), player.getCurrentPosition() + 10_000)));
        toggle.setOnClickListener(v -> { if (player.isPlaying()) { player.pause(); toggle.setText("▶"); }
            else { player.start(); toggle.setText("Ⅱ"); } });
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar bar) { }
            public void onStopTrackingTouch(SeekBar bar) { player.seekTo(bar.getProgress()); }
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) { }
        });
        menu.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("ویدئو")
            .setItems(new String[]{"ذخیرهٔ ویدئو در گوشی (بدون رمز)", "حذف قطعی ویدئو"}, (d, choice) -> {
                if (choice == 0) {
                    Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    create.setType("video/mp4"); create.addCategory(Intent.CATEGORY_OPENABLE);
                    create.putExtra(Intent.EXTRA_TITLE, "private-video.mp4");
                    externalPicker = true; pickerStartedAt = System.currentTimeMillis();
                    startActivityForResult(create, EXPORT_JPEG);
                } else new AlertDialog.Builder(this).setMessage("این ویدئو برای همیشه حذف شود؟")
                    .setNegativeButton("انصراف", null)
                    .setPositiveButton("حذف", (dialog, which) -> {
                        stopVideo(); String album = currentAlbum;
                        doWork(() -> vault.deleteMedia(album, id), this::galleryScreen);
                    }).show();
            }).show());
        player.setOnClickListener(v -> { boolean visible = controls.getVisibility() == View.VISIBLE;
            controls.setVisibility(visible ? View.GONE : View.VISIBLE);
            exit.setVisibility(visible ? View.GONE : View.VISIBLE); });
        String album = currentAlbum; int token = screenToken;
        doWork(() -> vault.prepareVideo(album, id), () -> {
            if (token != screenToken || !vault.isUnlocked()) { vault.clearPlayback(); return; }
            player.setOnPreparedListener(mp -> { player.start(); toggle.setText("Ⅱ");
                seek.setMax(Math.max(1, player.getDuration())); });
            player.setOnCompletionListener(mp -> toggle.setText("▶"));
            player.setOnErrorListener((mp, what, extra) -> { toast("پخش ویدئو ممکن نیست؛ کدک گوشی را بررسی کنید"); return true; });
            player.setVideoPath(new File(getNoBackupFilesDir(), "playback.mp4").getAbsolutePath());
            Runnable[] update = new Runnable[1];
            update[0] = () -> { if (token != screenToken || playingVideo != player) return;
                seek.setMax(Math.max(1, player.getDuration()));
                seek.setProgress(player.getCurrentPosition());
                time.setText(clock(player.getCurrentPosition()) + " / " + clock(player.getDuration()));
                main.postDelayed(update[0], 450);
            };
            main.post(update[0]);
        });
    }

    private TextView playerControl(String label, LinearLayout row) {
        TextView view = text(label, 22, 0xffffffff, true);
        view.setGravity(Gravity.CENTER);
        row.addView(view, new LinearLayout.LayoutParams(0, dp(60), 1));
        return view;
    }

    private void settingsScreen() {
        reset(); screen = 3; addText(content, "تنظیمات", 27, TEXT, true, 18);
        LinearLayout security = card(content, 28);
        addText(security, "حریم خصوصی", 21, TEXT, true, 0);
        addText(security, "●  رمزگذاری روی دستگاه: فعال", 15, PURPLE, true, 16);
        addText(security, "●  جلوگیری از اسکرین‌شات: فعال", 15, PURPLE, true, 12);
        addText(security, "●  اینترنت و اثر انگشت: غیرفعال", 15, PURPLE, true, 12);
        addText(security, "●  پین ۴ رقمی برای گاوصندوق‌های تازه؛ گاوصندوق قبلی با رمز قبلی باز می‌شود.", 15, MUTED, false, 12);
        action(security, "قفل‌کردن فوری", () -> { vault.lock(); loginScreen(); }, false);
        LinearLayout appearance = card(content, 22);
        addText(appearance, "ظاهر برنامه", 21, TEXT, true, 0);
        addText(appearance, "رنگ درخشش دکمه‌ها را انتخاب کن", 14, MUTED, false, 8);
        action(appearance, "بنفش روشن", () -> { accent = PURPLE; settingsScreen(); }, false);
        action(appearance, "آبی الکتریکی", () -> { accent = 0xff19b6ec; settingsScreen(); }, false);
        LinearLayout about = card(content, 22);
        addText(about, "گالری مخفی • نسخهٔ آزمایشی ۰.۵", 17, TEXT, true, 0);
        addText(about, "ساخته شده توسط @CACTUSNETT", 14, MUTED, false, 8);
        addText(about, "عکس JPEG و ویدئو MP4 پشتیبانی می‌شوند. هنگام پخش ویدئو فایل موقت در فضای خصوصی برنامه ساخته می‌شود. بازیابی رمز و پشتیبان‌گیری نداریم.", 14, MUTED, false, 12);
        action(content, "← بازگشت", this::galleryScreen, false);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        externalPicker = false;
        if (System.currentTimeMillis() - pickerStartedAt > 120_000L) {
            vault.lock(); loginScreen(); return;
        }
        if (result != RESULT_OK || data == null || !vault.isUnlocked()) return;
        if (request == PICK_JPEG) {
            List<Uri> uris = new ArrayList<>();
            ClipData clip = data.getClipData();
            if (clip != null) for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
            else if (data.getData() != null) uris.add(data.getData());
            if (!uris.isEmpty()) {
                String album = currentAlbum; boolean videos = videoTab;
                doWork(() -> {
                    for (Uri uri : uris) {
                        if (videos) vault.importVideo(uri, album);
                        else vault.importPhoto(uri, album);
                    }
                }, () -> { toast(uris.size() + " فایل رمزگذاری شد"); galleryScreen(); });
            }
        } else if (request == EXPORT_JPEG && selected != null && data.getData() != null) {
            String id = selected;
            String album = currentAlbum;
            doWork(() -> vault.exportMedia(album, id, data.getData()),
                    () -> toast("نسخهٔ خروجی رمزگذاری‌نشده است"));
        }
    }

    @Override protected void onStart() { super.onStart(); foreground = true; }
    @Override protected void onStop() {
        foreground = false;
        stopVideo();
        if (!externalPicker && !busy && vault != null && vault.isUnlocked()) {
            vault.lock(); loginScreen();
        }
        super.onStop();
    }

    @Override public void onBackPressed() {
        if (vault.isUnlocked() && screen != 1) galleryScreen();
        else { vault.lock(); super.onBackPressed(); }
    }
    @Override protected void onDestroy() {
        vault.lock(); worker.shutdownNow(); main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
