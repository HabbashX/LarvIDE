package com.larv.ide.ui.view;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.larv.ide.R;

/** Three pulsing dots used while the agent is thinking. */
public class ThinkingDotsView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float phase;
    private ValueAnimator animator;

    public ThinkingDotsView(Context context) {
        this(context, null);
    }

    public ThinkingDotsView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        paint.setColor(ContextCompat.getColor(context, R.color.agent_accent));
        setWillNotDraw(false);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float density = getResources().getDisplayMetrics().density;
        float radius = 2.6f * density;
        float gap = 8f * density;
        float cx = getWidth() / 2f - gap;
        float cy = getHeight() / 2f;
        for (int i = 0; i < 3; i++) {
            double wave = Math.sin(phase - i * 0.8);
            float lift = Math.max(0f, (float) wave);
            float alpha = 0.25f + 0.75f * lift;
            float r = radius * (0.82f + 0.38f * lift);
            float y = cy - lift * 3.5f * density;
            float x = cx + i * gap;
            // Soft halo first, then the dot: reads as a glow, not a hard edge.
            paint.setAlpha((int) (alpha * 0.18f * 255));
            canvas.drawCircle(x, y, r * 2.2f, paint);
            paint.setAlpha((int) (alpha * 255));
            canvas.drawCircle(x, y, r, paint);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (Motion.reduced(getContext())) {
            invalidate();
            return;
        }
        animator = ValueAnimator.ofFloat(0f, (float) (Math.PI * 2));
        animator.setDuration(1500);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(a -> {
            phase = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        super.onDetachedFromWindow();
    }
}
