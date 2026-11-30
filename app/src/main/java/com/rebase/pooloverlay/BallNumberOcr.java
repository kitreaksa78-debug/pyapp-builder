package com.rebase.pooloverlay;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;

import com.google.android.gms.tasks.Task;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Reads the printed digit from each detected ball crop using on-device ML Kit OCR. */
public final class BallNumberOcr implements AutoCloseable {
    public interface ResultListener { void onResults(List<BallMarker> markers); }

    private final TextRecognizer recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
    private volatile long lastSubmittedMs;
    private volatile boolean closed;

    /** Limit OCR to about 2 batches/second to avoid overloading mid-range phones. */
    public void recognize(Bitmap frame, List<BallMarker> markers,
                          int overlayWidth, int overlayHeight, ResultListener listener) {
        if (closed || frame == null || frame.isRecycled() || markers == null || markers.isEmpty()
                || overlayWidth <= 0 || overlayHeight <= 0) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastSubmittedMs < 500L) return;
        lastSubmittedMs = now;

        final int count = markers.size();
        final BallMarker[] output = new BallMarker[count];
        final AtomicInteger remaining = new AtomicInteger(count);
        final float sx = (float) frame.getWidth() / overlayWidth;
        final float sy = (float) frame.getHeight() / overlayHeight;

        for (int i = 0; i < count; i++) {
            final int index = i;
            BallMarker source = markers.get(i);
            // Do not reuse the HSV-estimated digit: an unreadable crop must remain unknown.
            output[i] = new BallMarker(source.x, source.y, source.radius, 0, source.colorArgb);
            Bitmap crop = makeDigitCrop(frame, source, sx, sy);
            if (crop == null) {
                finishOne(remaining, output, listener);
                continue;
            }
            try {
                Task<Text> task = recognizer.process(InputImage.fromBitmap(crop, 0));
                task.addOnSuccessListener(text -> {
                    int digit = parseBallNumber(text == null ? "" : text.getText());
                    BallMarker old = markers.get(index);
                    output[index] = new BallMarker(old.x, old.y, old.radius, digit, old.colorArgb);
                }).addOnCompleteListener(done -> {
                    if (!crop.isRecycled()) crop.recycle();
                    finishOne(remaining, output, listener);
                });
            } catch (RuntimeException ex) {
                if (!crop.isRecycled()) crop.recycle();
                finishOne(remaining, output, listener);
            }
        }
    }

    private static void finishOne(AtomicInteger remaining, BallMarker[] output, ResultListener listener) {
        if (remaining.decrementAndGet() == 0 && listener != null) {
            List<BallMarker> result = new ArrayList<>(output.length);
            Collections.addAll(result, output);
            listener.onResults(Collections.unmodifiableList(result));
        }
    }

    private static Bitmap makeDigitCrop(Bitmap frame, BallMarker marker, float sx, float sy) {
        float cx = marker.x * sx;
        float cy = marker.y * sy;
        float radius = marker.radius * Math.min(sx, sy);
        int side = Math.max(12, Math.round(radius * 2.35f));
        int left = Math.max(0, Math.round(cx - side / 2f));
        int top = Math.max(0, Math.round(cy - side / 2f));
        int right = Math.min(frame.getWidth(), left + side);
        int bottom = Math.min(frame.getHeight(), top + side);
        int width = right - left, height = bottom - top;
        if (width < 8 || height < 8) return null;
        Bitmap raw = Bitmap.createBitmap(frame, left, top, width, height);
        Bitmap enlarged = Bitmap.createBitmap(width * 4, height * 4, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(enlarged);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        ColorMatrix matrix = new ColorMatrix();
        matrix.setSaturation(0f);
        paint.setColorFilter(new ColorMatrixColorFilter(matrix));
        canvas.drawBitmap(raw, null, new android.graphics.Rect(0, 0, enlarged.getWidth(), enlarged.getHeight()), paint);
        raw.recycle();
        return enlarged;
    }

    private static int parseBallNumber(String text) {
        if (text == null || text.isEmpty()) return 0;
        // ML Kit may return one line containing a digit plus punctuation/noise.
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '0' && c <= '9') digits.append(c);
        }
        if (digits.length() == 0) return 0;
        try {
            int value = Integer.parseInt(digits.toString());
            return value >= 1 && value <= 15 ? value : 0;
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    @Override public void close() {
        closed = true;
        recognizer.close();
    }
}
