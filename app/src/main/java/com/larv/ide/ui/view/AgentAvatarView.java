package com.larv.ide.ui.view;

import android.animation.ObjectAnimator;
import android.content.Context;
import android.util.AttributeSet;
import android.view.animation.OvershootInterpolator;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import com.larv.ide.R;

/**
 * The Larv mascot head with agent states: idle, thinking (sway), writing
 * (bounce), done (pop) and error (shake). Cheap view animations, skipped when
 * the system disables animations.
 */
public class AgentAvatarView extends ImageView {

    public static final int STATE_IDLE = 0;
    public static final int STATE_THINKING = 1;
    public static final int STATE_WRITING = 2;
    public static final int STATE_DONE = 3;
    public static final int STATE_ERROR = 4;

    private int state = -1;
    private ObjectAnimator animator;

    public AgentAvatarView(Context context) {
        this(context, null);
    }

    public AgentAvatarView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        setImageResource(R.drawable.ic_larv_agent);
    }

    public int getAgentState() {
        return state;
    }

    public void setAgentState(int newState) {
        if (newState == state) return;
        state = newState;
        stopAnimator();
        animate().cancel();
        setRotation(0f);
        setTranslationX(0f);
        setTranslationY(0f);
        setScaleX(1f);
        setScaleY(1f);
        if (Motion.reduced(getContext())) return;

        switch (newState) {
            case STATE_THINKING:
                animator = ObjectAnimator.ofFloat(this, "rotation", -6f, 6f);
                animator.setDuration(1200);
                animator.setRepeatCount(ObjectAnimator.INFINITE);
                animator.setRepeatMode(ObjectAnimator.REVERSE);
                animator.start();
                break;
            case STATE_WRITING:
                animator = ObjectAnimator.ofFloat(this, "translationY", 0f,
                    -getResources().getDisplayMetrics().density * 3f);
                animator.setDuration(240);
                animator.setRepeatCount(ObjectAnimator.INFINITE);
                animator.setRepeatMode(ObjectAnimator.REVERSE);
                animator.start();
                break;
            case STATE_DONE:
                animate().scaleX(1.3f).scaleY(1.3f).setDuration(160)
                    .withEndAction(() -> animate().scaleX(1f).scaleY(1f)
                        .setInterpolator(new OvershootInterpolator())
                        .setDuration(260).start())
                    .start();
                break;
            case STATE_ERROR:
                animator = ObjectAnimator.ofFloat(this, "translationX",
                    0f, -dp(3), dp(3), -dp(2), dp(2), 0f);
                animator.setDuration(420);
                animator.start();
                break;
            default:
                break;
        }
    }

    private void stopAnimator() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimator();
        animate().cancel();
        super.onDetachedFromWindow();
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
