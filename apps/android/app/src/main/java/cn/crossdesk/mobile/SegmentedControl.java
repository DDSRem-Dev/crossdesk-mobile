package cn.crossdesk.mobile;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.IntConsumer;

/** Liquid Glass sliding segmented control (dark segmentTrack + concentric glass thumb). */
@android.annotation.SuppressLint("ViewConstructor")
final class SegmentedControl extends LinearLayout {
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF highlight = new RectF(), destination = new RectF();
    private final float innerRadius;
    private final IntConsumer changed;
    private int selected;
    private ValueAnimator animator;
    private int slideThreshold, selectionBeforeSlide;
    private float downX, downY;
    private boolean sliding;

    SegmentedControl(MobileUi ui, String[] titles, int selection, boolean enabled, IntConsumer changed) {
        super(ui.context);
        this.changed = changed;
        selected = Math.max(-1, Math.min(titles.length - 1, selection));
        int inset = ui.dp(MobileUi.SEGMENT_INSET);
        int height = ui.dp(MobileUi.SEGMENT_HEIGHT) - inset * 2;
        innerRadius = ui.dp(LiquidGlass.R_SM); // 10dp concentric inside 12dp track
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(inset, inset, inset, inset);
        GradientDrawable track = new GradientDrawable();
        track.setColor(LiquidGlass.SEGMENT_TRACK);
        track.setCornerRadius(ui.dp(LiquidGlass.R_MD)); // 12dp
        track.setStroke(Math.max(1, ui.dp(0.5f)), LiquidGlass.CARD_STROKE);
        setBackground(track);

        fillPaint.setColor(ui.selection);
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(Math.max(1f, ui.dp(0.65f)));

        for (int i = 0; i < titles.length; i++) {
            final int index = i;
            TextView choice = ui.action(titles[i], i == selected ? LiquidGlass.INK_PRIMARY : LiquidGlass.INK_SECONDARY, () -> select(index));
            choice.setTextSize(12.5f);
            choice.setSingleLine();
            choice.setAutoSizeTextTypeUniformWithConfiguration(9, 13, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
            choice.setMinHeight(height);
            choice.setSelected(i == selected);
            choice.setTypeface(Typeface.create("sans-serif-medium", i == selected ? Typeface.BOLD : Typeface.NORMAL));
            choice.setEnabled(enabled);
            choice.setAlpha(enabled ? 1f : 0.42f);
            addView(choice, new LayoutParams(0, height, 1));
        }
    }

    private RectF selectedBounds() {
        if (selected < 0 || selected >= getChildCount()) return new RectF();
        View choice = getChildAt(selected);
        return new RectF(choice.getLeft(), choice.getTop(), choice.getRight(), choice.getBottom());
    }

    void enableSliding() {
        slideThreshold = ViewConfiguration.get(getContext()).getScaledTouchSlop();
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        if (slideThreshold > 0) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = event.getX();
                    downY = event.getY();
                    sliding = false;
                    break;
                case MotionEvent.ACTION_MOVE:
                    float dx = Math.abs(event.getX() - downX);
                    if (dx > slideThreshold && dx > Math.abs(event.getY() - downY)) {
                        sliding = true;
                        selectionBeforeSlide = selected;
                        getParent().requestDisallowInterceptTouchEvent(true);
                        return true;
                    }
                    break;
            }
        }
        return super.onInterceptTouchEvent(event);
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!sliding) return super.onTouchEvent(event);
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_CANCEL) {
            setSelection(selectionBeforeSlide);
            sliding = false;
        } else if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) {
            float x = Math.max(getPaddingLeft(), Math.min(getWidth() - getPaddingRight() - 1, event.getX()));
            for (int i = 0; i < getChildCount(); ++i) {
                View item = getChildAt(i);
                if (item.isEnabled() && x >= item.getLeft() && x < item.getRight()) {
                    setSelection(i);
                    break;
                }
            }
            if (action == MotionEvent.ACTION_UP) {
                sliding = false;
                if (selected != selectionBeforeSlide) changed.accept(selected);
            }
        }
        return true;
    }

    private void select(int index) {
        if (index == selected) return;
        setSelection(index);
        changed.accept(index);
    }

    void setSelection(int index) {
        if (index == selected) return;
        selected = index;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            child.setSelected(i == selected);
            if (child instanceof TextView) {
                TextView tv = (TextView) child;
                tv.setTextColor(i == selected ? LiquidGlass.INK_PRIMARY : LiquidGlass.INK_SECONDARY);
                tv.setTypeface(Typeface.create("sans-serif-medium", i == selected ? Typeface.BOLD : Typeface.NORMAL));
            }
        }
        cancelAnimation();
        destination.set(selectedBounds());
        if (destination.isEmpty() || !isAttachedToWindow() || !isLaidOut() || highlight.isEmpty() || !ValueAnimator.areAnimatorsEnabled()) {
            highlight.set(destination);
            invalidate();
        } else {
            RectF start = new RectF(highlight), end = new RectF(destination);
            ValueAnimator next = ValueAnimator.ofFloat(0, 1);
            animator = next;
            next.setDuration(220);
            next.setInterpolator(LiquidGlass.DISCLOSURE_EASE);
            next.addUpdateListener(value -> {
                if (animator != value) return;
                float f = (float) value.getAnimatedValue();
                highlight.set(start.left + (end.left - start.left) * f,
                        start.top + (end.top - start.top) * f,
                        start.right + (end.right - start.right) * f,
                        start.bottom + (end.bottom - start.bottom) * f);
                invalidate();
            });
            next.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator value) {
                    if (animator == value) {
                        animator = null;
                        highlight.set(destination);
                        invalidate();
                    }
                }
            });
            next.start();
        }
    }

    void setOptionsEnabled(boolean enabled) {
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).setEnabled(enabled);
            getChildAt(i).setAlpha(enabled ? 1f : 0.42f);
        }
        if (!enabled) {
            cancelAnimation();
            highlight.set(destination);
            invalidate();
        }
    }

    private void cancelAnimation() {
        ValueAnimator old = animator;
        animator = null;
        if (old != null) old.cancel();
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        RectF bounds = selectedBounds();
        if (!destination.equals(bounds)) {
            cancelAnimation();
            destination.set(bounds);
            highlight.set(bounds);
        }
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        if (!highlight.isEmpty()) {
            boolean light = LiquidGlass.isLightTheme();
            fillPaint.setShader(new LinearGradient(0, highlight.top, 0, highlight.bottom,
                    light ? 0xFAFFFFFF : 0x30FFFFFF,
                    light ? 0xEBFFFFFF : 0x1AFFFFFF, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(highlight, innerRadius, innerRadius, fillPaint);
            rimPaint.setShader(new LinearGradient(0, highlight.top, 0, highlight.bottom,
                    light ? 0x260F172A : 0x44FFFFFF,
                    light ? 0x160F172A : 0x10FFFFFF, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(highlight, innerRadius, innerRadius, rimPaint);
        }
        super.dispatchDraw(canvas);
    }

    @Override protected void onDetachedFromWindow() {
        cancelAnimation();
        highlight.set(destination);
        super.onDetachedFromWindow();
    }
}
