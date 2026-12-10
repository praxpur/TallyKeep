package cn.localledger.app;

import android.view.View;
import android.view.ViewGroup;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

final class SystemBars {
  static void applyWithBottomNavigation(android.widget.LinearLayout root, View navigationInset) {
    if (root == null) return;
    final int baseLeft = root.getPaddingLeft();
    final int baseTop = root.getPaddingTop();
    final int baseRight = root.getPaddingRight();
    ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
      Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
      Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
      int bottom = Math.max(bars.bottom, ime.bottom);
      int l = baseLeft + bars.left;
      int t = baseTop + bars.top;
      int r = baseRight + bars.right;
      if (view.getPaddingLeft() != l || view.getPaddingTop() != t
          || view.getPaddingRight() != r || view.getPaddingBottom() != 0) {
        view.setPadding(l, t, r, 0);
      }
      if (navigationInset != null) {
        ViewGroup.LayoutParams params = navigationInset.getLayoutParams();
        if (params != null && params.height != bottom) {
          params.height = bottom;
          navigationInset.setLayoutParams(params);
        }
      }
      return insets;
    });
    requestInsets(root);
  }

  static void apply(View root) {
    if (root == null) return;
    final int baseLeft = root.getPaddingLeft();
    final int baseTop = root.getPaddingTop();
    final int baseRight = root.getPaddingRight();
    final int baseBottom = root.getPaddingBottom();
    ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
      Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
      Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
      int l = baseLeft + bars.left;
      int t = baseTop + bars.top;
      int r = baseRight + bars.right;
      int b = baseBottom + Math.max(bars.bottom, ime.bottom);
      if (view.getPaddingLeft() != l || view.getPaddingTop() != t
          || view.getPaddingRight() != r || view.getPaddingBottom() != b) {
        view.setPadding(l, t, r, b);
      }
      return insets;
    });
    requestInsets(root);
  }

  private static void requestInsets(View view) {
    if (view.isAttachedToWindow()) {
      ViewCompat.requestApplyInsets(view);
    } else {
      view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
        @Override public void onViewAttachedToWindow(View v) {
          v.removeOnAttachStateChangeListener(this);
          ViewCompat.requestApplyInsets(v);
        }

        @Override public void onViewDetachedFromWindow(View v) {}
      });
    }
  }
}
