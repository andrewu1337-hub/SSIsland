package app.ssisland;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * Обновление SSIsland: смотрим последнюю сборку на GitHub, спрашиваем «Точно обновить?»,
 * сами скачиваем файл (с понятным прогрессом: сколько скачано, скорость, что происходит)
 * и передаём его установщику Android. Настройки острова сохраняются.
 */
final class Updater {

    // код приложения — в закрытом репозитории, готовые сборки — в открытом SS-Apps (там сборки всех приложений)
    private static final String API = "https://api.github.com/repos/andrewu1337-hub/SS-Apps/releases?per_page=60";
    private static final String PREFIX = "ssisland-";
    private static final String ASSET = "SSIsland.apk";
    private static final String APK = "https://github.com/andrewu1337-hub/SS-Apps/releases";
    private static final String NL = System.lineSeparator();

    private Updater() {
    }

    static int currentBuild(Context c) {
        try {
            return (int) c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode();
        } catch (Exception e) {
            return 0;
        }
    }

    // ------------------------------------------------------------ окно прогресса

    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static volatile boolean cancelled;
    private static volatile boolean running;
    private static AlertDialog dialog;
    private static TextView stepText, detailText;
    private static ProgressBar bar;
    /** Окно подтверждения установки, если его не удалось показать сразу (приложение было свёрнуто). */
    static Intent pendingConfirm;
    private static WeakReference<Activity> host = new WeakReference<>(null);
    private static boolean hooked;
    private static int resumed;

    /** Следим, открыто ли приложение на экране: окно установки показываем только поверх него. */
    private static void hook(Activity a) {
        host = new WeakReference<>(a);
        if (hooked) return;
        hooked = true;
        resumed = 1;
        a.getApplication().registerActivityLifecycleCallbacks(new android.app.Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityResumed(Activity act) {
                resumed++;
                host = new WeakReference<>(act);
                if (pendingConfirm != null) {
                    Intent i = pendingConfirm;
                    pendingConfirm = null;
                    try {
                        act.startActivity(i);
                    } catch (Exception ignored) {
                        // окно установки больше недоступно
                    }
                }
            }

            @Override
            public void onActivityPaused(Activity act) {
                resumed = Math.max(0, resumed - 1);
            }

            @Override
            public void onActivityCreated(Activity act, android.os.Bundle b) { }

            @Override
            public void onActivityStarted(Activity act) { }

            @Override
            public void onActivityStopped(Activity act) { }

            @Override
            public void onActivitySaveInstanceState(Activity act, android.os.Bundle b) { }

            @Override
            public void onActivityDestroyed(Activity act) { }
        });
    }

    private static void showDialog(Activity a, int build) {
        Context c = a;
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(c, 24);
        box.setPadding(p, Ui.dp(c, 8), p, Ui.dp(c, 4));
        stepText = Ui.text(c, "Подключаюсь к GitHub…", 15, Ui.TEXT, true);
        box.addView(stepText);
        bar = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(true);
        bar.setMax(1000);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, Ui.dp(c, 18));
        bp.topMargin = Ui.dp(c, 14);
        box.addView(bar, bp);
        detailText = Ui.text(c, "Сборка " + build, 13, Ui.TEXT2, false);
        detailText.setPadding(0, Ui.dp(c, 8), 0, 0);
        detailText.setGravity(Gravity.START);
        box.addView(detailText);
        TextView hint = Ui.text(c, "Можно свернуть приложение — окно установки появится, когда вы вернётесь.",
                12, Ui.TEXT2, false);
        hint.setPadding(0, Ui.dp(c, 10), 0, 0);
        box.addView(hint);
        dialog = Ui.dialog(a)
                .setTitle("Обновление " + Prefs.appName())
                .setView(box)
                .setCancelable(false)
                .setNegativeButton("Отмена", (d, w) -> {
                    cancelled = true;
                    Toast.makeText(a, "Обновление отменено", Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private static void step(String step, String detail, int permille) {
        ui.post(() -> {
            if (stepText != null) stepText.setText(step);
            if (detailText != null && detail != null) detailText.setText(detail);
            if (bar != null) {
                if (permille < 0) {
                    bar.setIndeterminate(true);
                } else {
                    bar.setIndeterminate(false);
                    bar.setProgress(permille);
                }
            }
        });
    }

    private static void closeDialog() {
        ui.post(() -> {
            try {
                if (dialog != null && dialog.isShowing()) dialog.dismiss();
            } catch (Exception ignored) {
                // окно уже закрыто
            }
            dialog = null;
            stepText = null;
            detailText = null;
            bar = null;
        });
    }

    /** Ошибка: закрыть прогресс и объяснить, что случилось, с кнопкой «Повторить». */
    private static void fail(String title, String why, String url, int build) {
        running = false;
        closeDialog();
        ui.post(() -> {
            Activity a = host.get();
            if (a == null || a.isFinishing()) {
                return;
            }
            Ui.dialog(a)
                    .setTitle(title)
                    .setMessage(why)
                    .setPositiveButton("Повторить", (d, w) -> start(a, url, build))
                    .setNegativeButton("Закрыть", null)
                    .show();
        });
    }

    // ------------------------------------------------------------ проверка

    /** Последняя сборка на GitHub: {номер, ссылка на файл}. Номер -1 и текст ошибки — если узнать не вышло. */
    private static Object[] latest() {
        int latest = -1;
        String url = APK;
        String err = null;
        try {
            // в SS-Apps лежат сборки разных приложений — берём самую новую с нашим именем
            JSONArray all = new JSONArray(get(API));
            for (int r = 0; r < all.length(); r++) {
                JSONObject j = all.optJSONObject(r);
                if (j == null || j.optBoolean("draft") || j.optBoolean("prerelease")) continue;
                String tag = j.optString("tag_name");
                if (!tag.startsWith(PREFIX)) continue;
                int n;
                try {
                    n = Integer.parseInt(tag.substring(PREFIX.length()).trim());
                } catch (NumberFormatException e) {
                    continue;
                }
                if (n <= latest) continue;
                String found = null;
                JSONArray assets = j.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject o = assets.optJSONObject(i);
                        if (o != null && ASSET.equals(o.optString("name"))) found = o.optString("browser_download_url", null);
                    }
                }
                if (found == null) continue;
                latest = n;
                url = found;
            }
            if (latest < 0) err = "На GitHub пока нет сборок " + Prefs.appName() + ".";
        } catch (java.net.UnknownHostException e) {
            err = "Нет интернета — проверьте сеть и попробуйте ещё раз.";
        } catch (java.net.SocketTimeoutException e) {
            err = "GitHub долго не отвечает — попробуйте чуть позже.";
        } catch (Exception e) {
            err = "Не получилось узнать последнюю сборку (" + e.getClass().getSimpleName() + ").";
        }
        return new Object[]{latest, url, err};
    }

    private static void offer(Activity a, int found, int current, String apk) {
        Ui.dialog(a)
                .setTitle("Обновить SSIsland?")
                .setMessage("Есть новая сборка " + found + " (у вас — " + current + ")." + NL + NL
                        + "Точно обновить? Настройки острова сохранятся.")
                .setPositiveButton("Обновить", (d, w) -> start(a, apk, found))
                .setNegativeButton("Не сейчас", null)
                .show();
    }

    static void check(Activity a) {
        if (running && dialog != null && dialog.isShowing()) {
            Toast.makeText(a, "Обновление уже идёт", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(a, "Проверяю обновления…", Toast.LENGTH_SHORT).show();
        int current = currentBuild(a);
        new Thread(() -> {
            Object[] r = latest();
            int found = (Integer) r[0];
            String apk = (String) r[1];
            String error = (String) r[2];
            a.runOnUiThread(() -> {
                if (a.isFinishing()) return;
                if (found < 0) {
                    Ui.dialog(a).setTitle("Не получилось проверить обновления")
                            .setMessage(error == null ? "Попробуйте ещё раз." : error)
                            .setPositiveButton("Хорошо", null).show();
                } else if (found <= current) {
                    Ui.dialog(a)
                            .setTitle("Обновлений нет")
                            .setMessage("У вас последняя версия — сборка " + current + ".")
                            .setPositiveButton("Хорошо", null)
                            .show();
                } else {
                    offer(a, found, current, apk);
                }
            });
        }, "SSIsland-update-check").start();
    }

    private static final long AUTO_EVERY = 6 * 3600 * 1000L;
    private static volatile boolean autoBusy;

    /** Тихая проверка при открытии приложения, не чаще раза в 6 часов. Есть новая сборка — предложить обновить. */
    static void autoCheck(Activity a) {
        long now = System.currentTimeMillis();
        long last = Prefs.sp().getLong("upd_auto_checked", 0L);
        if (autoBusy || running || (now - last < AUTO_EVERY && now >= last)) return;
        autoBusy = true;
        Prefs.put("upd_auto_checked", now);
        hook(a);
        int current = currentBuild(a);
        new Thread(() -> {
            try {
                Object[] r = latest();
                int found = (Integer) r[0];
                String apk = (String) r[1];
                if (found <= current) return; // нет новой сборки или нет сети — молчим
                ui.post(() -> {
                    Activity h = host.get();
                    if (h == null || h.isFinishing() || running || resumed <= 0) return;
                    offer(h, found, current, apk);
                });
            } finally {
                autoBusy = false;
            }
        }, "SSIsland-update-auto").start();
    }

    // ------------------------------------------------------------ скачивание

    private static void start(Activity a, String url, int build) {
        if (!a.getPackageManager().canRequestPackageInstalls()) {
            Ui.dialog(a)
                    .setTitle("Нужно разрешение")
                    .setMessage("Разрешите «" + Prefs.appName() + "» устанавливать обновления: в настройках включите "
                            + "«Разрешить установку из этого источника», вернитесь и нажмите «Проверить обновления» ещё раз.")
                    .setPositiveButton("Открыть настройки", (d, w) -> {
                        try {
                            a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + a.getPackageName())));
                        } catch (Exception e) {
                            Toast.makeText(a, "Откройте настройки телефона → Приложения → " + Prefs.appName(), Toast.LENGTH_LONG).show();
                        }
                    })
                    .setNegativeButton("Отмена", null)
                    .show();
            return;
        }
        hook(a);
        cancelled = false;
        running = true;
        showDialog(a, build);
        Context app = a.getApplicationContext();
        new Thread(() -> download(app, url, build), "SSIsland-update").start();
    }

    private static void download(Context app, String url, int build) {
        File file = new File(app.getCacheDir(), "update.apk");
        //noinspection ResultOfMethodCallIgnored
        file.delete();
        HttpURLConnection h = null;
        try {
            step("Подключаюсь к GitHub…", "Сборка " + build, -1);
            h = (HttpURLConnection) new URL(url).openConnection();
            h.setConnectTimeout(15000);
            h.setReadTimeout(20000);
            h.setInstanceFollowRedirects(true);
            h.setRequestProperty("User-Agent", "SSIsland-Android");
            int code = h.getResponseCode();
            if (code != 200) {
                fail("Обновление не скачалось", "GitHub ответил ошибкой " + code + ". Попробуйте чуть позже.", url, build);
                return;
            }
            long total = h.getContentLengthLong();
            long done = 0, lastUi = 0, lastBytes = 0, lastT = System.currentTimeMillis();
            double speed = 0;
            byte[] buf = new byte[64 * 1024];
            try (InputStream in = h.getInputStream(); OutputStream out = new FileOutputStream(file)) {
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (cancelled) {
                        running = false;
                        //noinspection ResultOfMethodCallIgnored
                        file.delete();
                        return;
                    }
                    out.write(buf, 0, n);
                    done += n;
                    long now = System.currentTimeMillis();
                    if (now - lastUi > 250) {
                        double inst = (done - lastBytes) / Math.max(0.001, (now - lastT) / 1000.0);
                        speed = speed == 0 ? inst : speed * 0.7 + inst * 0.3;
                        lastBytes = done;
                        lastT = now;
                        lastUi = now;
                        String d = total > 0
                                ? mb(done) + " из " + mb(total) + " · " + mb((long) speed) + "/с"
                                + (speed > 0 ? " · осталось " + left((total - done) / speed) : "")
                                : mb(done) + " · " + mb((long) speed) + "/с";
                        int pm = total > 0 ? (int) (done * 1000 / total) : -1;
                        step("Скачиваю сборку " + build + (total > 0 ? " — " + (pm / 10) + "%" : "…"), d, pm);
                    }
                }
            }
            if (total > 0 && done < total) {
                fail("Обновление скачалось не до конца", "Связь прервалась на " + mb(done) + " из " + mb(total)
                        + ". Нажмите «Повторить».", url, build);
                return;
            }
        } catch (java.net.UnknownHostException e) {
            fail("Нет интернета", "Не получается подключиться к GitHub. Проверьте сеть и нажмите «Повторить».", url, build);
            return;
        } catch (java.net.SocketTimeoutException e) {
            fail("Связь слишком медленная", "Скачивание остановилось — сервер долго не отвечал. Нажмите «Повторить».", url, build);
            return;
        } catch (Exception e) {
            if (cancelled) {
                running = false;
                return;
            }
            fail("Обновление не скачалось", "Ошибка: " + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : " — " + e.getMessage()), url, build);
            return;
        } finally {
            if (h != null) h.disconnect();
        }
        if (cancelled) {
            running = false;
            return;
        }

        // проверяем файл: это точно SSIsland
        step("Проверяю файл…", mb(file.length()), 1000);
        PackageInfo pi = app.getPackageManager().getPackageArchiveInfo(file.getAbsolutePath(), 0);
        if (pi == null || !app.getPackageName().equals(pi.packageName)) {
            fail("Файл обновления повреждён", "Скачанный файл не похож на SSIsland. Нажмите «Повторить».", url, build);
            return;
        }
        install(app, file, url, build);
    }

    // ------------------------------------------------------------ установка

    private static void install(Context app, File file, String url, int build) {
        step("Готовлю установку…", "Сейчас Android спросит, обновить ли приложение", -1);
        PackageInstaller.Session session = null;
        try {
            PackageInstaller pi = app.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params =
                    new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(app.getPackageName());
            params.setSize(file.length());
            int id = pi.createSession(params);
            session = pi.openSession(id);
            try (InputStream in = new FileInputStream(file);
                 OutputStream out = session.openWrite("base.apk", 0, file.length())) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                session.fsync(out);
            }
            Intent cb = new Intent(app, UpdateReceiver.class).putExtra("build", build).putExtra("url", url);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE;
            PendingIntent pend = PendingIntent.getBroadcast(app, id, cb, flags);
            session.commit(pend.getIntentSender());
            session.close();
            step("Подтвердите обновление", "В окне Android нажмите «Обновить». Приложение перезапустится само.", 1000);
        } catch (Exception e) {
            if (session != null) session.abandon();
            fail("Не получилось начать установку", "Ошибка: " + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : " — " + e.getMessage()), url, build);
        }
    }

    /** Ответ установщика Android (из UpdateReceiver). */
    static void onInstallerResult(Context c, Intent i) {
        int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        int build = i.getIntExtra("build", 0);
        String url = i.getStringExtra("url");
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @SuppressWarnings("deprecation")
            Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm == null) return;
            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            Activity a = host.get();
            if (resumed > 0 && a != null && !a.isFinishing()) {
                try {
                    a.startActivity(confirm);
                    return;
                } catch (Exception ignored) {
                    // покажем позже
                }
            }
            pendingConfirm = confirm; // приложение свёрнуто — покажем, когда его снова откроют
            return;
        }
        running = false;
        closeDialog();
        if (status == PackageInstaller.STATUS_SUCCESS) return; // приложение сейчас перезапустится
        String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        String why;
        switch (status) {
            case PackageInstaller.STATUS_FAILURE_ABORTED:
                why = "Установку отменили. Можно повторить в любой момент: Настройки → «Проверить обновления».";
                break;
            case PackageInstaller.STATUS_FAILURE_STORAGE:
                why = "На телефоне мало места. Освободите около 100 МБ и повторите.";
                break;
            case PackageInstaller.STATUS_FAILURE_CONFLICT:
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE:
                why = "Android не принял обновление поверх текущей версии (подпись не совпадает). "
                        + "Скачайте SSIsland.apk со страницы проекта и установите заново.";
                break;
            case PackageInstaller.STATUS_FAILURE_BLOCKED:
                why = "Установку заблокировал телефон. Проверьте разрешение «Установка из этого источника».";
                break;
            default:
                why = "Android не установил обновление" + (msg == null ? "." : ": " + msg);
        }
        ui.post(() -> {
            Activity a = host.get();
            if (a != null && !a.isFinishing()) {
                Ui.dialog(a).setTitle("Обновление не установлено").setMessage(why)
                        .setPositiveButton("Повторить", (d, w) -> {
                            if (url == null) check(a);
                            else start(a, url, build);
                        })
                        .setNegativeButton("Закрыть", null).show();
            } else {
                Toast.makeText(c, why, Toast.LENGTH_LONG).show();
            }
        });
    }

    /** Приложение снова открыто: если окно установки не показалось — показать сейчас; после обновления — сказать об этом. */
    static void onResume(Activity a) {
        int now = currentBuild(a);
        int last = Prefs.sp().getInt("last_build", 0);
        if (last != now) {
            Prefs.put("last_build", now);
            if (last > 0 && now > last) {
                Toast.makeText(a, Prefs.appName() + " обновлён — сборка " + now, Toast.LENGTH_LONG).show();
            }
        }
    }

    private static String mb(long bytes) {
        return String.format(Locale.ROOT, "%.1f МБ", bytes / 1048576.0).replace('.', ',');
    }

    private static String left(double sec) {
        if (sec < 1) return "секунда";
        if (sec < 60) return Math.round(sec) + " с";
        return Math.round(sec / 60) + " мин";
    }

    private static String get(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(10000);
        h.setRequestProperty("User-Agent", "SSIsland-Android");
        h.setRequestProperty("Accept", "application/vnd.github+json");
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } finally {
            h.disconnect();
        }
    }
}
