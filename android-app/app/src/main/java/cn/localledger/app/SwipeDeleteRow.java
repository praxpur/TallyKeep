package cn.localledger.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.TextView;
import com.google.android.material.color.MaterialColors;

/** Reveals a trailing delete action while leaving deletion to the confirmation dialog. */
final class SwipeDeleteRow extends FrameLayout {
    private static final int ACTION_WIDTH_DP = 84;
    private static final int ACTION_GAP_DP = 4;
    private static final int CARD_RADIUS_DP = 16;

    private final View content;
    private final TextView deleteAction;
    private final int actionWidth;
    private final int touchSlop;
    private float startX;
    private float startY;
    private float startTranslation;
    private boolean dragging;

    SwipeDeleteRow(Context context, View content, Runnable onDelete) {
        super(context);
        this.content = content;
        actionWidth = dp(ACTION_WIDTH_DP);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

        int onErrorContainer = MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnErrorContainer, Color.WHITE);
        int errorContainer = MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorErrorContainer, 0xffba1a1a);
        float cornerRadius = dp(CARD_RADIUS_DP);

        deleteAction = new TextView(context);
        deleteAction.setText("删除");
        deleteAction.setTextSize(14);
        deleteAction.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        deleteAction.setGravity(Gravity.CENTER);
        deleteAction.setContentDescription("删除这笔账单");
        deleteAction.setTextColor(onErrorContainer);

        GradientDrawable background = new GradientDrawable();
        background.setColor(errorContainer);
        background.setCornerRadius(cornerRadius);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(cornerRadius);
        int rippleColor = Color.argb(40, Color.red(onErrorContainer),
                Color.green(onErrorContainer), Color.blue(onErrorContainer));
        deleteAction.setBackground(new RippleDrawable(
                ColorStateList.valueOf(rippleColor), background, mask));
        deleteAction.setVisibility(INVISIBLE);

        addView(deleteAction, new LayoutParams(
                actionWidth - dp(ACTION_GAP_DP), LayoutParams.MATCH_PARENT, Gravity.RIGHT));
        addView(content, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        deleteAction.setOnClickListener(view -> {
            settle(false);
            if (onDelete != null) onDelete.run();
        });
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                content.animate().cancel();
                startX = event.getX();
                startY = event.getY();
                startTranslation = content.getTranslationX();
                dragging = false;
                break;
            case MotionEvent.ACTION_MOVE:
                float dx = event.getX() - startX;
                float dy = event.getY() - startY;
                if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy)
                        && (dx < 0 || startTranslation < 0)) {
                    dragging = true;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                break;
            default:
                break;
        }
        return super.onInterceptTouchEvent(event);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!dragging) return super.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                float translation = startTranslation + event.getX() - startX;
                deleteAction.setVisibility(VISIBLE);
                content.setTranslationX(Math.max(-actionWidth, Math.min(0, translation)));
                return true;
            case MotionEvent.ACTION_UP:
                settle(content.getTranslationX() <= -actionWidth / 2f);
                break;
            case MotionEvent.ACTION_CANCEL:
                settle(startTranslation <= -actionWidth / 2f);
                break;
            default:
                return true;
        }
        dragging = false;
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
        return true;
    }

    private void settle(boolean open) {
        content.animate().cancel();
        if (open) deleteAction.setVisibility(VISIBLE);
        content.animate().translationX(open ? -actionWidth : 0).setDuration(150)
                .withEndAction(() -> deleteAction.setVisibility(open ? VISIBLE : INVISIBLE))
                .start();
    }
}
