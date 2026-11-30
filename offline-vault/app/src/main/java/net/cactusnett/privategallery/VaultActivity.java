package net.cactusnett.privategallery;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Persian-language offline image vault; deliberately has no biometric or network integration. */
public final class VaultActivity extends Activity {
    private static final int PICK_JPEG = 10, EXPORT_JPEG = 11;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private VaultStore vault;
    private LinearLayout root;
    private String selected;
    private boolean busy;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        vault = new VaultStore(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        root.setPadding(28, 28, 28, 28);
        root.setBackgroundColor(0xff111827);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(root);
        setContentView(scroll);
        title(getString(R.string.app_name));
        title(getString(R.string.credit));
        main.postDelayed(this::loginScreen, 1100);
    }

    private void clear() { root.removeAllViews(); }
    private TextView title(String text) {
        TextView view = new TextView(this);
        view.setText(text); view.setTextColor(0xffffffff);
        view.setTextSize(22); view.setGravity(Gravity.CENTER);
        view.setPadding(8, 18, 8, 18);
        root.addView(view);
        return view;
    }
    private Button button(String text, Runnable action) {
        Button b = new Button(this); b.setText(text); b.setAllCaps(false);
        root.addView(b, new LinearLayout.LayoutParams(-1, -2));
        b.setOnClickListener(v -> { if (!busy) action.run(); });
        return b;
    }
    private void notice(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }

    private void runTask(Work task, Runnable success) {
        if (busy) return;
        busy = true;
        worker.execute(() -> {
            try {
                task.run();
                main.post(() -> { if (isFinishing() || isDestroyed()) return; busy = false; success.run(); });
            } catch (Exception error) {
                main.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    busy = false;
                    notice("عملیات ناموفق: " + error.getMessage());
                });
            }
        });
    }
    private interface Work { void run() throws Exception; }

    private void loginScreen() {
        if (isFinishing() || isDestroyed()) return;
        clear(); title("گالری مخفی");
        title(vault.isInitialized() ? "رمز عبور را وارد کنید" : "برای گالری رمز عبور بسازید (حداقل ۱۰ نویسه)");
        EditText password = new EditText(this);
        password.setHint("رمز عبور"); password.setSingleLine(true);
        password.setTextColor(0xffffffff); password.setHintTextColor(0xffaab0c0);
        password.setInputType(0x00000081); // TYPE_CLASS_TEXT | TYPE_TEXT_VARIATION_PASSWORD
        root.addView(password, new LinearLayout.LayoutParams(-1, -2));
        button(vault.isInitialized() ? "بازکردن" : "ساخت گالری", () -> {
            char[] chars = password.getText().toString().toCharArray();
            password.setText("");
            if (chars.length == 0) { notice("رمز را وارد کنید"); return; }
            runTask(() -> {
                try {
                    if (vault.isInitialized()) {
                        if (!vault.unlock(chars)) throw new IllegalArgumentException("رمز نادرست است");
                    } else vault.create(chars);
                } finally { Arrays.fill(chars, '\0'); }
            }, this::galleryScreen);
        });
    }

    private void galleryScreen() {
        clear(); title("تصاویر رمزگذاری‌شده");
        button("افزودن عکس JPEG", () -> {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            pick.setType("image/jpeg"); pick.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(pick, PICK_JPEG);
        });
        button("قفل‌کردن گالری", () -> { vault.lock(); selected = null; loginScreen(); });
        List<String> ids = vault.list();
        if (ids.isEmpty()) title("هنوز عکسی وارد نشده است");
        for (int i = 0; i < ids.size(); i++) {
            final String id = ids.get(i);
            button("عکس " + (i + 1), () -> showImage(id));
        }
    }

    private void showImage(String id) {
        selected = id; clear(); title("نمایش عکس");
        ImageView view = new ImageView(this);
        view.setAdjustViewBounds(true);
        root.addView(view, new LinearLayout.LayoutParams(-1, -2));
        runTask(() -> {
            Bitmap image = vault.image(id);
            main.post(() -> { if (!isFinishing() && !isDestroyed() && id.equals(selected)) view.setImageBitmap(image); });
        }, () -> {});
        button("خروجی گرفتن از عکس", () -> {
            Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            create.setType("image/jpeg"); create.addCategory(Intent.CATEGORY_OPENABLE);
            create.putExtra(Intent.EXTRA_TITLE, "gallery-photo.jpg");
            startActivityForResult(create, EXPORT_JPEG);
        });
        button("حذف قطعی عکس", () -> new AlertDialog.Builder(this)
                .setMessage("این عکس برای همیشه از گالری حذف شود؟")
                .setNegativeButton("انصراف", null)
                .setPositiveButton("حذف", (d, w) -> runTask(() -> vault.delete(id), () -> {
                    selected = null; galleryScreen();
                })).show());
        button("بازگشت", () -> { selected = null; view.setImageDrawable(null); galleryScreen(); });
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null || !vault.isUnlocked()) return;
        android.net.Uri uri = data.getData();
        if (request == PICK_JPEG) {
            runTask(() -> vault.importJpeg(uri), () -> { notice("عکس رمزگذاری و ذخیره شد"); galleryScreen(); });
        } else if (request == EXPORT_JPEG && selected != null) {
            String id = selected;
            runTask(() -> vault.exportJpeg(id, uri), () -> notice("عکس صادر شد؛ فایل خروجی رمزگذاری‌شده نیست"));
        }
    }

    @Override public void onBackPressed() {
        if (selected != null) { selected = null; galleryScreen(); }
        else { vault.lock(); super.onBackPressed(); }
    }
    @Override protected void onDestroy() {
        vault.lock(); worker.shutdownNow(); main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
