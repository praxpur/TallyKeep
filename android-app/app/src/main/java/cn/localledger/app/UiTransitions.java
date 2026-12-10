package cn.localledger.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.app.Activity;
import android.content.Context;
import android.graphics.Path;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.Scroller;
import androidx.transition.AutoTransition;
import androidx.transition.TransitionManager;
import androidx.viewpager.widget.ViewPager;
import java.lang.reflect.Field;

/** Shared Material 3 motion curves and low-overhead view/activity transitions. */
final class UiTransitions {
  static final int DURATION_TAB_SLIDE = 280;
  static final int DURATION_SUBPAGE_ENTER = 220;
  static final int DURATION_SUBPAGE_BACK = 190;
  private static final float SLIDE_DISTANCE_DP = 30f;

  private static final Interpolator EMPHASIZED = createEmphasizedInterpolator();

  private UiTransitions() {}

  private static Interpolator createEmphasizedInterpolator() {
    Path path = new Path();
    path.moveTo(0f, 0f);
    path.cubicTo(0.05f, 0f, 0.133333f, 0.06f, 0.166666f, 0.4f);
    path.cubicTo(0.208333f, 0.82f, 0.25f, 1f, 1f, 1f);
    return new PathInterpolator(path);
  }

  private static float dp(View view, float value) {
    return value * view.getResources().getDisplayMetrics().density;
  }

  /** Plays a crisp Material shared-axis-X entrance after swapping view content synchronously. */
  static void playSlideTransition(View target, int direction) {
    if (target == null) return;
    target.animate().cancel();
    if (direction == 0) {
      target.setAlpha(1f);
      target.setTranslationX(0f);
      return;
    }
    target.setAlpha(0.25f);
    target.setTranslationX(direction * dp(target, SLIDE_DISTANCE_DP));
    target.animate()
        .alpha(1f)
        .translationX(0f)
        .setDuration(direction > 0 ? DURATION_SUBPAGE_ENTER : DURATION_SUBPAGE_BACK)
        .setInterpolator(EMPHASIZED)
        .withLayer()
        .setListener(new AnimatorListenerAdapter() {
          @Override public void onAnimationCancel(Animator animation) {
            target.setAlpha(1f);
            target.setTranslationX(0f);
          }

          @Override public void onAnimationEnd(Animator animation) {
            target.setAlpha(1f);
            target.setTranslationX(0f);
          }
        })
        .start();
  }

  /** Animates an overlay container sliding in cleanly from the trailing edge. */
  static void showOverlay(View overlay) {
    if (overlay == null) return;
    overlay.animate().cancel();
    overlay.setVisibility(View.VISIBLE);
    overlay.setAlpha(0f);
    overlay.setTranslationX(dp(overlay, SLIDE_DISTANCE_DP));
    overlay.animate()
        .alpha(1f)
        .translationX(0f)
        .setDuration(DURATION_SUBPAGE_ENTER)
        .setInterpolator(EMPHASIZED)
        .withLayer()
        .setListener(new AnimatorListenerAdapter() {
          @Override public void onAnimationCancel(Animator animation) {
            overlay.setAlpha(1f);
            overlay.setTranslationX(0f);
          }
        })
        .start();
  }

  /** Animates an overlay container sliding out and hides it when finished. */
  static void hideOverlay(View overlay) {
    if (overlay == null || overlay.getVisibility() == View.GONE) return;
    overlay.animate().cancel();
    overlay.animate()
        .alpha(0f)
        .translationX(dp(overlay, SLIDE_DISTANCE_DP))
        .setDuration(DURATION_SUBPAGE_BACK)
        .setInterpolator(EMPHASIZED)
        .withLayer()
        .setListener(new AnimatorListenerAdapter() {
          private boolean canceled;

          @Override public void onAnimationCancel(Animator animation) {
            canceled = true;
          }

          @Override public void onAnimationEnd(Animator animation) {
            if (!canceled) {
              overlay.setVisibility(View.GONE);
              overlay.setAlpha(1f);
              overlay.setTranslationX(0f);
            }
          }
        })
        .start();
  }

  /** Smooths expand/collapse and row changes without tearing down the parent container. */
  static void beginLayoutTransition(ViewGroup container) {
    if (container == null || !container.isLaidOut()) return;
    AutoTransition transition = new AutoTransition();
    transition.setDuration(180L);
    transition.setInterpolator(EMPHASIZED);
    TransitionManager.beginDelayedTransition(container, transition);
  }

  /** Installs emphasized ViewPager scrolling and temporary hardware layers during page slides. */
  static void configureViewPager(ViewPager pager, View[] pages) {
    if (pager == null) return;
    try {
      Field scrollerField = ViewPager.class.getDeclaredField("mScroller");
      scrollerField.setAccessible(true);
      scrollerField.set(pager, new FixedDurationScroller(pager.getContext(), DURATION_TAB_SLIDE));
    } catch (ReflectiveOperationException ignored) {
      // Fallback safely to ViewPager's default Scroller if field visibility changes.
    }
    pager.setPageTransformer(false, (page, position) -> {
      float abs = Math.abs(position);
      page.setAlpha(abs >= 1f ? 1f : 0.90f + 0.10f * (1f - abs));
    });
    pager.addOnPageChangeListener(new ViewPager.SimpleOnPageChangeListener() {
      @Override public void onPageScrollStateChanged(int state) {
        int layer = state == ViewPager.SCROLL_STATE_IDLE ? View.LAYER_TYPE_NONE : View.LAYER_TYPE_HARDWARE;
        if (pages == null) return;
        for (View page : pages) {
          if (page != null && page.getLayerType() != layer) {
            page.setLayerType(layer, null);
          }
        }
      }
    });
  }

  static void applyFadeTransition(Activity activity) {
    if (activity != null) {
      activity.overridePendingTransition(R.anim.fade_cross_enter, R.anim.fade_cross_exit);
    }
  }

  private static final class FixedDurationScroller extends Scroller {
    private final int durationMs;

    FixedDurationScroller(Context context, int durationMs) {
      super(context, EMPHASIZED);
      this.durationMs = durationMs;
    }

    @Override public void startScroll(int startX, int startY, int dx, int dy) {
      super.startScroll(startX, startY, dx, dy, durationMs);
    }

    @Override public void startScroll(int startX, int startY, int dx, int dy, int duration) {
      super.startScroll(startX, startY, dx, dy, durationMs);
    }
  }
}
