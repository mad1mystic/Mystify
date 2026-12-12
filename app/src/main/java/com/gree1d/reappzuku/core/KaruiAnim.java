package com.gree1d.reappzuku.core;

import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.view.View;
import android.view.ViewGroup;

/**
 * Mystify animation helpers, in the spirit of LightBoard's hand-rolled
 * easing: tiny maths functions fed to framework animators. No animation
 * library, no extra dependency — smoothness comes from the curves, not
 * from a framework. All interpolators are pure functions of t.
 */
public final class KaruiAnim {

    private KaruiAnim() {
    }

    /** Cubic ease-out: fast start, gentle settle. The Karui default. */
    public static float easeOutCubic(float t) {
        float u = 1f - t;
        return 1f - u * u * u;
    }

    /** Cubic ease-in-out for reversible moves (expand/collapse). */
    public static float easeInOutCubic(float t) {
        return t < 0.5f
                ? 4f * t * t * t
                : 1f - (float) Math.pow(-2f * t + 2f, 3) / 2f;
    }

    /** Slight overshoot on settle, for small accents like chevrons. */
    public static float easeOutBack(float t) {
        float c1 = 1.70158f;
        float c3 = c1 + 1f;
        float u = t - 1f;
        return 1f + c3 * u * u * u + c1 * u * u;
    }

    public static final TimeInterpolator EASE_OUT = t -> easeOutCubic(clamp01(t));
    public static final TimeInterpolator EASE_IN_OUT = t -> easeInOutCubic(clamp01(t));
    public static final TimeInterpolator EASE_OUT_BACK = t -> easeOutBack(clamp01(t));

    public static float clamp01(float t) {
        return t < 0f ? 0f : (t > 1f ? 1f : t);
    }

    public static int measuredHeight(View view) {
        int widthSpec = View.MeasureSpec.makeMeasureSpec(
                view.getMeasuredWidth() > 0 ? view.getMeasuredWidth()
                        : view.getRootView().getWidth(),
                View.MeasureSpec.AT_MOST);
        int heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        view.measure(widthSpec, heightSpec);
        return view.getMeasuredHeight();
    }

    /**
     * Animates a view's layout height between two pixel values.
     * On end the height is released back to WRAP_CONTENT unless
     * {@code keepHeight} is set by the caller afterwards.
     */
    public static ValueAnimator animateHeight(View view, int from, int to, Runnable onEnd) {
        ValueAnimator animator = ValueAnimator.ofInt(from, to);
        animator.setDuration(260);
        animator.setInterpolator(EASE_IN_OUT);
        animator.addUpdateListener(a -> {
            ViewGroup.LayoutParams params = view.getLayoutParams();
            if (params != null) {
                params.height = (Integer) a.getAnimatedValue();
                view.setLayoutParams(params);
            }
        });
        if (onEnd != null) {
            animator.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(android.animation.Animator animation) {
                    onEnd.run();
                }
            });
        }
        animator.start();
        return animator;
    }
}
