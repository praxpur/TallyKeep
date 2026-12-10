package cn.localledger.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * Budget progress bar with rounded Material 3 track/fill and optional
 * current-time pace tick marker matching 小星记账's budget progress indicator.
 */
final class BudgetProgressView extends View {
  private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF rect = new RectF();

  private float progress = 0f;
  private float pace = -1f;

  BudgetProgressView(Context context, int trackColor, int fillColor, int markerColor) {
    super(context);
    trackPaint.setColor(trackColor);
    fillPaint.setColor(fillColor);
    markerPaint.setColor(markerColor);
    markerPaint.setStrokeCap(Paint.Cap.ROUND);
    float d = context.getResources().getDisplayMetrics().density;
    markerPaint.setStrokeWidth(Math.max(2f * d, 2f));
  }

  void setColors(int trackColor, int fillColor, int markerColor) {
    trackPaint.setColor(trackColor);
    fillPaint.setColor(fillColor);
    markerPaint.setColor(markerColor);
    invalidate();
  }

  void setValues(int permille, float paceFraction) {
    this.progress = Math.max(0f, Math.min(1f, permille / 1000f));
    this.pace = paceFraction;
    invalidate();
  }

  @Override
  protected void onDraw(Canvas canvas) {
    super.onDraw(canvas);
    int w = getWidth();
    int h = getHeight();
    if (w <= 0 || h <= 0) return;

    float d = getResources().getDisplayMetrics().density;
    float barHeight = Math.min(h, Math.max(4f * d, h * 0.45f));
    float top = (h - barHeight) / 2f;
    float radius = barHeight / 2f;

    rect.set(0f, top, w, top + barHeight);
    canvas.drawRoundRect(rect, radius, radius, trackPaint);

    if (progress > 0f) {
      float fillRight = Math.max(barHeight, w * progress);
      rect.set(0f, top, Math.min(w, fillRight), top + barHeight);
      canvas.drawRoundRect(rect, radius, radius, fillPaint);
    }

    if (pace >= 0f && pace <= 1f) {
      float stroke = markerPaint.getStrokeWidth();
      float half = stroke / 2f;
      float x = Math.max(half, Math.min(w - half, w * pace));
      canvas.drawLine(x, half, x, h - half, markerPaint);
    }
  }
}
