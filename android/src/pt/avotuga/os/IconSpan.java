package pt.avotuga.os;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.text.style.ReplacementSpan;

/** Draws an icon inline before a label, vertically centred on the text, followed by a gap. */
final class IconSpan extends ReplacementSpan {
    private final Drawable icon;
    private final int gapPx;

    IconSpan(Drawable icon, int gapPx) {
        this.icon = icon;
        this.gapPx = gapPx;
    }

    @Override
    public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
        return icon == null ? 0 : icon.getBounds().width() + gapPx;
    }

    @Override
    public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top, int y,
                     int bottom, Paint paint) {
        if (icon == null) return;
        Paint.FontMetrics fm = paint.getFontMetrics();
        float centre = y + (fm.ascent + fm.descent) / 2f;
        int h = icon.getBounds().height();
        canvas.save();
        canvas.translate(x, centre - h / 2f);
        icon.draw(canvas);
        canvas.restore();
    }
}
