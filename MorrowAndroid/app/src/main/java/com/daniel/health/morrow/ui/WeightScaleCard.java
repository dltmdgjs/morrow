package com.daniel.health.morrow.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.Gravity;
import android.util.TypedValue;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.widget.TextViewCompat;
import com.daniel.health.morrow.data.WeightScaleSeed;
import java.math.BigDecimal;
import java.util.function.Consumer;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Bathroom-scale presentation shared by the record editor and isolated layout verification. */
@SuppressLint("ViewConstructor")
public final class WeightScaleCard extends LinearLayout {
    private final TextView value, reference, difference;
    private final ActionButton less, more;
    private final WeightRulerView ruler;
    private BigDecimal comparison;

    public WeightScaleCard(Context context, BigDecimal initial, Consumer<BigDecimal> selected) {
        super(context);
        setOrientation(VERTICAL);
        setTag("weight-scale-card");
        setPadding(dp(context, 20), dp(context, 24), dp(context, 20), dp(context, 22));
        setBackground(round(context, WHITE, 28, LINE));
        TextView label = text(context, "기록할 체중", 13, MUTED, false);
        label.setGravity(Gravity.CENTER); addView(label);
        value = text(context, "", 56, INK, true);
        value.setTag("weight-scale-value"); value.setGravity(Gravity.CENTER);
        value.setMinHeight(dp(context, 76));
        value.setMaxLines(1);
        value.setAutoSizeTextTypeUniformWithConfiguration(18, 56, 1, TypedValue.COMPLEX_UNIT_SP);
        TextView unit = text(context, "kg", 16, MUTED, false);
        unit.setSingleLine(true);
        unit.setPadding(dp(context, 7), dp(context, 18), 0, 0);
        unit.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        // Reserve the unit before measuring the number, including at large font scales.
        LinearLayout reading = new LinearLayout(context) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                unit.measure(MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthSpec),MeasureSpec.AT_MOST),
                        MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED));
                value.setMaxWidth(Math.max(0,MeasureSpec.getSize(widthSpec)-unit.getMeasuredWidth()));
                super.onMeasure(widthSpec,heightSpec);
            }
        };
        reading.setOrientation(HORIZONTAL); reading.setGravity(Gravity.CENTER);
        reading.addView(value, new LayoutParams(-2, -2));reading.addView(unit);add(this,reading,8);
        difference = text(context, "", 12, MUTED, false);
        difference.setGravity(Gravity.CENTER); difference.setMinHeight(dp(context, 24));
        add(this, difference, 4);
        ruler = new WeightRulerView(context, initial, weight -> {
            renderValue(weight); selected.accept(weight);
        });
        ruler.setOnPreviewChanged(this::renderValue);
        add(this, ruler, 16);
        TextView hint = text(context, "눈금을 좌우로 밀어 조절하세요", 12, MUTED, false);
        hint.setGravity(Gravity.CENTER); add(this, hint, 4);
        LinearLayout controls = row(context);
        less = button(context, "− 0.1", false, () -> ruler.adjustSteps(-1));
        less.setMaxLines(1);TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(less,10,14,1,TypedValue.COMPLEX_UNIT_SP);
        less.setContentDescription("체중 0.1킬로그램 줄이기");
        more = button(context, "+ 0.1", false, () -> ruler.adjustSteps(1));
        more.setMaxLines(1);TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(more,10,14,1,TypedValue.COMPLEX_UNIT_SP);
        more.setContentDescription("체중 0.1킬로그램 늘리기");
        controls.addView(less, new LayoutParams(dp(context, 84), dp(context, 48)));
        TextView step = text(context, "0.1 kg 단위", 11, MUTED, false); step.setGravity(Gravity.CENTER);
        controls.addView(step, new LayoutParams(0, -2, 1));
        controls.addView(more, new LayoutParams(dp(context, 84), dp(context, 48)));
        add(this, controls, 18);
        reference = text(context, "", 12, MUTED, false); reference.setGravity(Gravity.CENTER);
        reference.setTag("weight-scale-reference"); add(this, reference, 14);
        renderValue(initial);
    }

    public WeightRulerView ruler() { return ruler; }
    public void setLoading(boolean loading) {
        if(loading){value.setText("—");value.setContentDescription("이전 체중 확인 중");difference.setText("");}
        else renderValue(ruler.selectedWeight());
    }
    public void setSelectedWeight(BigDecimal weight) { ruler.setSelectedWeight(weight); renderValue(weight); }
    public void setReference(String label, BigDecimal previousWeight) {
        reference.setText(label); comparison = previousWeight; renderValue(ruler.selectedWeight());
    }

    private void renderValue(BigDecimal weight) {
        String reading = WeightScaleSeed.display(weight);
        value.setText(reading);
        value.setContentDescription("선택 체중 " + reading + "킬로그램");
        if (comparison == null) { difference.setText(""); return; }
        BigDecimal change = weight.subtract(comparison);
        difference.setText(change.signum() == 0 ? "이전 기록과 같아요"
                : "이전 기록보다 " + (change.signum() > 0 ? "+" : "−")
                + WeightScaleSeed.display(change.abs()) + " kg");
    }

    @Override public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        if (ruler != null) { ruler.setEnabled(enabled); less.setEnabled(enabled); more.setEnabled(enabled); }
    }
}
