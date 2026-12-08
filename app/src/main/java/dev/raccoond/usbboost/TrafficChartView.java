package dev.raccoond.usbboost;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

public class TrafficChartView extends View {
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint secondaryBarPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private List<Long> samples = new ArrayList<>();
    private List<Long> secondarySamples = new ArrayList<>();
    private String leftLabel = "5 хв";
    private String rightLabel = "ЗАРАЗ";
    private String emptyMessage = "Увімкни фільтр, щоб бачити трафік";

    public TrafficChartView(Context context) {
        super(context);
        init();
    }

    public TrafficChartView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        setPadding(Math.round(dp(12)), Math.round(dp(10)),
                Math.round(dp(12)), Math.round(dp(8)));
        gridPaint.setColor(0xFF1C3827);
        gridPaint.setStrokeWidth(dp(1));
        barPaint.setColor(0xFF39FF88);
        secondaryBarPaint.setColor(0xFF39C5FF);
        textPaint.setColor(0xFF8DAE9A);
        textPaint.setTextSize(dp(9));
        textPaint.setTypeface(android.graphics.Typeface.MONOSPACE);
    }

    public void setSamples(List<Long> values) {
        samples = new ArrayList<>(values);
        secondarySamples = new ArrayList<>();
        invalidate();
    }

    public void setSeries(List<Long> primary, List<Long> secondary) {
        samples = new ArrayList<>(primary);
        secondarySamples = new ArrayList<>(secondary);
        invalidate();
    }

    public void setLabels(String left, String right, String empty) {
        leftLabel = left;
        rightLabel = right;
        emptyMessage = empty;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float left = getPaddingLeft();
        float top = getPaddingTop();
        float right = getWidth() - getPaddingRight();
        float bottom = getHeight() - getPaddingBottom() - dp(12);
        float chartHeight = bottom - top;
        float chartWidth = right - left;

        for (int line = 0; line <= 3; line++) {
            float y = top + chartHeight * line / 3f;
            canvas.drawLine(left, y, right, y, gridPaint);
        }
        canvas.drawText(leftLabel, left, getHeight() - dp(3), textPaint);
        canvas.drawText(rightLabel,
                Math.max(left, right - textPaint.measureText(rightLabel)),
                getHeight() - dp(3), textPaint);

        if (samples.isEmpty() && secondarySamples.isEmpty()) {
            textPaint.setTextSize(dp(10));
            float textWidth = textPaint.measureText(emptyMessage);
            canvas.drawText(emptyMessage, Math.max(left, (getWidth() - textWidth) / 2f),
                    top + chartHeight / 2f, textPaint);
            textPaint.setTextSize(dp(9));
            return;
        }

        long max = 1L;
        for (long value : samples) {
            max = Math.max(max, value);
        }
        for (long value : secondarySamples) {
            max = Math.max(max, value);
        }
        boolean paired = !secondarySamples.isEmpty();
        int count = Math.max(samples.size(), secondarySamples.size());
        float step = chartWidth / Math.max(1, count);
        if (paired) {
            float gap = dp(1);
            float barWidth = Math.max(dp(1), (step - gap) * 0.42f);
            float groupWidth = barWidth * 2f + gap;
            for (int i = 0; i < count; i++) {
                float startX = left + i * step + (step - groupWidth) / 2f;
                long primary = i < samples.size() ? samples.get(i) : 0L;
                long secondary = i < secondarySamples.size() ? secondarySamples.get(i) : 0L;
                drawBar(canvas, startX, bottom, chartHeight, primary, max, barWidth, barPaint);
                drawBar(canvas, startX + barWidth + gap, bottom, chartHeight,
                        secondary, max, barWidth, secondaryBarPaint);
            }
        } else {
            float barWidth = Math.max(dp(2), step * 0.68f);
            for (int i = 0; i < samples.size(); i++) {
                float x = left + i * step + (step - barWidth) / 2f;
                drawBar(canvas, x, bottom, chartHeight,
                        samples.get(i), max, barWidth, barPaint);
            }
        }
    }

    private void drawBar(Canvas canvas, float x, float bottom, float chartHeight,
                         long value, long max, float barWidth, Paint paint) {
        float ratio = Math.max(0f, Math.min(1f, value / (float) max));
        float height = Math.max(dp(1), ratio * chartHeight);
        canvas.drawRoundRect(x, bottom - height, x + barWidth, bottom,
                dp(1), dp(1), paint);
    }

    private float dp(int value) {
        return value * getResources().getDisplayMetrics().density;
    }
}

