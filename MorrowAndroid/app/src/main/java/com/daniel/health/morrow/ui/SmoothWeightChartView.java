package com.daniel.health.morrow.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;
import com.daniel.health.morrow.data.SmoothWeightCurve;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** A measured-weight chart: smooth dated connections without invented daily points. */
public final class SmoothWeightChartView extends View {
    public static final String TAG = "stats-weight-chart";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("M/d", Locale.KOREA);
    private static final String EMPTY = "체중 기록 없음";
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint.FontMetrics fontMetrics = new Paint.FontMetrics();
    private final Path linePath = new Path();
    private final float density;
    private final DecimalFormat decimal = new DecimalFormat("0.##", DecimalFormatSymbols.getInstance(Locale.KOREA));
    private final DecimalFormat scientific = new DecimalFormat("0.##E0", DecimalFormatSymbols.getInstance(Locale.KOREA));
    private SmoothWeightCurve curve = SmoothWeightCurve.from(null);
    private LocalDate start;
    private float[] pointX = new float[0], pointY = new float[0];
    private String minLabel = "", maxLabel = "", middleLabel = "";
    private String firstDate = "", middleDate = "", lastDate = "";
    private float plotLeft, plotRight, plotTop, plotBottom;
    private float minBaseline, maxBaseline, middleBaseline, dateBaseline, unitBaseline;
    private float firstDateX, middleDateX, lastDateX, labelX, emptyX, emptyBaseline;
    private boolean drawMiddleDate, drawMiddleWeight, canDraw;

    public SmoothWeightChartView(Context context) { this(context, null); }
    public SmoothWeightChartView(Context context, AttributeSet attributes) { this(context, attributes, 0); }
    public SmoothWeightChartView(Context context, AttributeSet attributes, int style) {
        super(context, attributes, style);
        density = getResources().getDisplayMetrics().density;
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        setTag(TAG);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setFocusable(true);
        updateTextSize();
        setData(null, null);
    }

    /** The view owns measured samples. Nonpositive/nonfinite values are missing, not zero kg. */
    public void setData(LocalDate start, double[] weights) {
        this.start = start;
        curve = SmoothWeightCurve.from(weights);
        pointX = new float[curve.pointCount()];
        pointY = new float[curve.pointCount()];
        minLabel = curve.pointCount() == 0 ? "" : number(curve.minimum());
        maxLabel = curve.pointCount() == 0 ? "" : number(curve.maximum());
        middleLabel = curve.pointCount() == 0 ? ""
                : number(curve.minimum() / 2 + curve.maximum() / 2);
        firstDate = date(0);
        lastDate = date(Math.max(0, curve.slotCount() - 1));
        middleDate = date(Math.max(0, (curve.slotCount() - 1) / 2));
        updateDescription();
        rebuildGeometry();
        requestLayout();
        invalidate();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        updateTextSize();
        float textHeight = fontMetrics.descent - fontMetrics.ascent;
        setMeasuredDimension(resolveSize(Math.round(240 * density) + getPaddingLeft() + getPaddingRight(), widthSpec),
                resolveSize(Math.round(146 * density + 3 * textHeight)
                        + getPaddingTop() + getPaddingBottom(), heightSpec));
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        rebuildGeometry();
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        // Padding or font scale can change independently of the outside bounds.
        rebuildGeometry();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!canDraw) return;
        int save = canvas.save();
        canvas.clipRect(getPaddingLeft(), getPaddingTop(), getWidth() - getPaddingRight(),
                getHeight() - getPaddingBottom());
        if (curve.pointCount() == 0) {
            textPaint.setColor(DesignUi.MUTED);
            canvas.drawText(EMPTY, emptyX, emptyBaseline, textPaint);
            canvas.restoreToCount(save);
            return;
        }
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(density);
        linePaint.setColor(DesignUi.LINE);
        canvas.drawLine(plotLeft, plotTop, plotRight, plotTop, linePaint);
        canvas.drawLine(plotLeft, (plotTop + plotBottom) / 2, plotRight,
                (plotTop + plotBottom) / 2, linePaint);
        canvas.drawLine(plotLeft, plotBottom, plotRight, plotBottom, linePaint);

        textPaint.setColor(DesignUi.MUTED);
        canvas.drawText("kg", labelX, unitBaseline, textPaint);
        if (curve.minimum() == curve.maximum()) {
            canvas.drawText(minLabel, labelX, middleBaseline, textPaint);
        } else {
            canvas.drawText(maxLabel, labelX, maxBaseline, textPaint);
            canvas.drawText(minLabel, labelX, minBaseline, textPaint);
            if (drawMiddleWeight) {
                canvas.drawText(middleLabel, labelX, middleBaseline, textPaint);
            }
        }
        canvas.drawText(firstDate, firstDateX, dateBaseline, textPaint);
        if (drawMiddleDate) canvas.drawText(middleDate, middleDateX, dateBaseline, textPaint);
        if (curve.slotCount() > 1) canvas.drawText(lastDate, lastDateX, dateBaseline, textPaint);

        linePaint.setColor(DesignUi.BLUE);
        linePaint.setStrokeWidth(2.5f * density);
        canvas.drawPath(linePath, linePaint);
        linePaint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < pointX.length; i++) {
            canvas.drawCircle(pointX[i], pointY[i], 3.5f * density, linePaint);
        }
        canvas.restoreToCount(save);
    }

    private void updateTextSize() {
        textPaint.setTextSize(11 * getResources().getDisplayMetrics().scaledDensity);
        textPaint.getFontMetrics(fontMetrics);
    }

    private void rebuildGeometry() {
        linePath.reset();
        float left = getPaddingLeft() + 2 * density;
        float right = getWidth() - getPaddingRight() - 2 * density;
        float top = getPaddingTop() + 2 * density;
        float bottom = getHeight() - getPaddingBottom() - 2 * density;
        float textHeight = fontMetrics.descent - fontMetrics.ascent;
        canDraw = right > left && bottom - top > 3 * textHeight + 16 * density;
        if (!canDraw) return;
        emptyX = Math.max(left, (left + right - textPaint.measureText(EMPTY)) / 2);
        emptyBaseline = (top + bottom - fontMetrics.ascent - fontMetrics.descent) / 2;
        if (curve.pointCount() == 0) return;

        labelX = left;
        float yLabelWidth = Math.max(textPaint.measureText(minLabel), textPaint.measureText(maxLabel));
        yLabelWidth = Math.max(yLabelWidth, textPaint.measureText(middleLabel));
        plotLeft = left + yLabelWidth + 10 * density;
        plotRight = right - 4 * density;
        unitBaseline = top - fontMetrics.ascent;
        plotTop = top + textHeight + 10 * density;
        dateBaseline = bottom - fontMetrics.descent;
        plotBottom = dateBaseline + fontMetrics.ascent - 12 * density;
        if (plotRight <= plotLeft || plotBottom <= plotTop) { canDraw = false; return; }
        maxBaseline = plotTop - (fontMetrics.ascent + fontMetrics.descent) / 2;
        minBaseline = plotBottom - (fontMetrics.ascent + fontMetrics.descent) / 2;
        middleBaseline = (plotTop + plotBottom - fontMetrics.ascent - fontMetrics.descent) / 2;
        drawMiddleWeight = !middleLabel.equals(minLabel) && !middleLabel.equals(maxLabel)
                && plotBottom - plotTop >= 3 * textHeight;

        float firstWidth = textPaint.measureText(firstDate), lastWidth = textPaint.measureText(lastDate);
        firstDateX = plotLeft;
        lastDateX = plotRight - lastWidth;
        if (curve.slotCount() <= 1) {
            firstDateX = Math.max(left, (plotLeft + plotRight - firstWidth) / 2);
        } else if (firstDateX + firstWidth + 6 * density > lastDateX) {
            // On narrow screens, the endpoint labels can borrow space from the y-axis gutter.
            firstDateX = left;
            lastDateX = right - lastWidth;
        }
        float midWidth = textPaint.measureText(middleDate);
        middleDateX = x((curve.slotCount() - 1) / 2) - midWidth / 2;
        drawMiddleDate = curve.slotCount() > 2 && middleDateX >= firstDateX + firstWidth + 8 * density
                && middleDateX + midWidth <= lastDateX - 8 * density;
        for (int point = 0; point < curve.pointCount(); point++) {
            pointX[point] = x(curve.dayIndex(point));
            pointY[point] = y(curve.normalizedValue(point));
        }
        linePath.moveTo(pointX[0], pointY[0]);
        for (int segment = 0; segment < curve.segmentCount(); segment++) {
            linePath.cubicTo(x(curve.control1Day(segment)), y(curve.control1Value(segment)),
                    x(curve.control2Day(segment)), y(curve.control2Value(segment)),
                    pointX[segment + 1], pointY[segment + 1]);
        }
    }

    private float x(double day) {
        return curve.slotCount() <= 1 ? (plotLeft + plotRight) / 2
                : plotLeft + (float) (day / (curve.slotCount() - 1)) * (plotRight - plotLeft);
    }

    private float y(double normalized) {
        return plotBottom - (float) normalized * (plotBottom - plotTop);
    }

    private String number(double weight) {
        return weight >= 100000 || weight < .01 ? scientific.format(weight) : decimal.format(weight);
    }

    private String date(int day) {
        if (start == null) return (day + 1) + "일";
        try { return DATE.format(start.plusDays(day)); }
        catch (RuntimeException invalidDate) { return (day + 1) + "일"; }
    }

    private void updateDescription() {
        if (curve.pointCount() == 0) {
            setContentDescription("체중 추이 차트. 표시할 체중 기록이 없습니다.");
            return;
        }
        StringBuilder description = new StringBuilder("체중 추이 차트. 실제 기록 ")
                .append(curve.pointCount()).append("개. ");
        for (int point = 0; point < curve.pointCount(); point++) {
            description.append(date(curve.dayIndex(point))).append(" ")
                    .append(number(curve.weight(point))).append(" kg. ");
        }
        if (curve.hasInternalGap()) {
            description.append("기록이 없는 날짜는 주변 실제 기록 사이를 부드럽게 연결합니다. ")
                    .append("연결선은 추이를 보여주며 빈 날짜의 체중을 기록한 값은 아닙니다.");
        } else if (curve.pointCount() > 1) {
            description.append("실제 체중 기록을 부드러운 선으로 연결합니다.");
        }
        setContentDescription(description.toString());
    }
}
