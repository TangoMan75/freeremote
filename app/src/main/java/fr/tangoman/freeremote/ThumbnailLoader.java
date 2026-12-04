package fr.tangoman.freeremote;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;

/**
 * Small asynchronous image loader with a memory cache and generated channel
 * tiles. It deliberately avoids third-party image libraries.
 */
final class ThumbnailLoader {

    private static final int TARGET_WIDTH = 192;
    private static final int TARGET_HEIGHT = 128;
    private static final int MAX_BYTES = 6 * 1024 * 1024;

    private final Context context;
    private final FreeboxOsClient client;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor;
    private final LruCache<String, Bitmap> cache;

    ThumbnailLoader(Context context, FreeboxOsClient client) {
        this.context = context.getApplicationContext();
        this.client = client;
        int cacheSize = (int) Math.min(
                Runtime.getRuntime().maxMemory() / 8 / 1024, 16 * 1024);
        cache = new LruCache<String, Bitmap>(cacheSize) {
            @Override
            protected int sizeOf(String key, Bitmap bitmap) {
                return Math.max(1, bitmap.getByteCount() / 1024);
            }
        };
        executor = Executors.newFixedThreadPool(3, new ThreadFactory() {
            private int count;

            @Override
            public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable,
                        "FreeRemoteThumbnail-" + (++count));
                thread.setDaemon(true);
                return thread;
            }
        });
    }

    void load(ImageView view, String key, String url,
              String label, String channelNumber) {
        view.setTag(key);
        Bitmap cached = cache.get(key);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        Bitmap placeholder = placeholder(label, channelNumber);
        view.setImageBitmap(placeholder);
        if (url == null || url.isEmpty()) {
            cache.put(key, placeholder);
            return;
        }
        Runnable task = () -> {
            Bitmap bitmap = null;
            try {
                byte[] bytes = client != null
                        ? client.loadResource(url) : download(url);
                bitmap = decode(bytes);
            } catch (Exception ignored) {
                // The generated tile below is a good fallback for a broken
                // logo or a box that does not serve programme pictures.
            }
            if (bitmap == null) {
                bitmap = placeholder;
            }
            Bitmap result = bitmap;
            cache.put(key, result);
            handler.post(() -> {
                if (key.equals(view.getTag())) {
                    view.setImageBitmap(result);
                }
            });
        };
        try {
            executor.execute(task);
        } catch (RejectedExecutionException ignored) {
            // The screen closed while the row was being bound.
        }
    }

    void shutdown() {
        executor.shutdownNow();
        cache.evictAll();
    }

    private Bitmap placeholder(String label, String channelNumber) {
        String key = "tile:" + label + ":" + channelNumber;
        Bitmap cached = cache.get(key);
        if (cached != null) {
            return cached;
        }
        Bitmap bitmap = Bitmap.createBitmap(
                TARGET_WIDTH, TARGET_HEIGHT, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(tileColor(label));

        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.WHITE);
        paint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(dp(38));

        String text = channelNumber;
        if (text == null || text.isEmpty()) {
            text = label == null || label.isEmpty()
                    ? "?" : label.substring(0, 1).toUpperCase(Locale.ROOT);
        }
        Paint.FontMetrics metrics = paint.getFontMetrics();
        float y = TARGET_HEIGHT / 2f - (metrics.ascent + metrics.descent) / 2f;
        canvas.drawText(text, TARGET_WIDTH / 2f, y, paint);
        cache.put(key, bitmap);
        return bitmap;
    }

    private int tileColor(String label) {
        int hash = label == null ? 0 : label.hashCode();
        int[] colors = {
                0xff1e5f8f, 0xff7a3d1f, 0xff2f6b3a,
                0xff6b2f5c, 0xff3d4f8f, 0xff7a5b1f
        };
        return colors[Math.floorMod(hash, colors.length)];
    }

    private Bitmap decode(byte[] bytes) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }
        int sample = 1;
        while (bounds.outWidth / (sample * 2) >= TARGET_WIDTH
                && bounds.outHeight / (sample * 2) >= TARGET_HEIGHT) {
            sample *= 2;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
    }

    private static byte[] download(String url) throws Exception {
        URL target = new URL(url);
        if (!"https".equalsIgnoreCase(target.getProtocol())) {
            throw new IllegalStateException("Insecure image URL");
        }
        HttpURLConnection connection =
                (HttpURLConnection) target.openConnection();
        try {
            connection.setConnectTimeout(4000);
            connection.setReadTimeout(8000);
            connection.setUseCaches(false);
            int status = connection.getResponseCode();
            if (status != 200) {
                throw new IllegalStateException("HTTP " + status);
            }
            try (InputStream input = connection.getInputStream();
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                    if (output.size() > MAX_BYTES) {
                        throw new IllegalStateException("Image is too large");
                    }
                }
                return output.toByteArray();
            }
        } finally {
            connection.disconnect();
        }
    }

    private int dp(int value) {
        return Math.round(android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics()));
    }
}
