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
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private List<Long> samples = new ArrayList<>();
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
        textPaint.setColor(0xFF8DAE9A);
        textPaint.setTextSize(dp(9));
        textPaint.setTypeface(android.graphics.Typeface.MONOSPACE);
    }

    public void setSamples(List<Long> values) {
        samples = new ArrayList<>(values);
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

        if (samples.isEmpty()) {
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
        float step = chartWidth / Math.max(1, samples.size());
        float barWidth = Math.max(dp(2), step * 0.68f);
        for (int i = 0; i < samples.size(); i++) {
            float ratio = Math.max(0f, Math.min(1f, samples.get(i) / (float) max));
            float height = Math.max(dp(1), ratio * chartHeight);
            float x = left + i * step + (step - barWidth) / 2f;
            canvas.drawRoundRect(x, bottom - height, x + barWidth, bottom,
                    dp(2), dp(2), barPaint);
        }
    }

    private float dp(int value) {
        return value * getResources().getDisplayMetrics().density;
    }
}

