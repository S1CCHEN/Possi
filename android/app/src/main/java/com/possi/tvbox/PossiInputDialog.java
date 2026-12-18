package com.possi.tvbox;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Possi 风格的原生输入弹窗（深玻璃卡片 + 白胶囊主按钮 + 幽灵取消按钮），
 * 替换原先的默认 AlertDialog：
 *  - 搜索页 / 输入弹层按「系统键盘」时的原生输入框（MainActivity.nativeInput）
 *  - 播放器在线字幕的 assrt Token / OpenSubtitles API Key 填写（PlayerActivity.editSubCredential）
 */
final class PossiInputDialog {

    private static final int C_SHEET = 0xF21A1A1C;
    private static final int C_LINE = 0x26FFFFFF;
    private static final int C_INK = 0xFFF4F4F6;
    private static final int C_INK2 = 0x99F4F4F6;
    private static final int C_FIELD = 0x14FFFFFF;
    private static final int C_FIELD_LINE = 0x26FFFFFF;
    private static final int C_GHOST = 0x14FFFFFF;
    private static final int C_GHOST_FOCUS = 0x33FFFFFF;
    private static final int C_PILL = 0xFFF5F5F7;
    private static final int C_PILL_FOCUS = 0xFFFFFFFF;
    private static final int C_PILL_INK = 0xFF17171A;

    interface Callback {
        /** text == null 表示取消（返回键 / 取消按钮 / 点外面） */
        void onResult(String text);
    }

    private PossiInputDialog() {
    }

    static void show(final Activity act, String title, String message, String initial,
                     String hint, final Callback cb) {
        if (act == null || act.isFinishing()) return;
        final float dp = act.getResources().getDisplayMetrics().density;
        final int screenW = act.getResources().getDisplayMetrics().widthPixels;

        final Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCancelable(true);
        dlg.setCanceledOnTouchOutside(true);

        FrameLayout root = new FrameLayout(act);
        int outer = Math.round(10f * dp);
        root.setPadding(outer, outer, outer, outer);
        root.setClipToPadding(false);

        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(C_SHEET);
        cardBg.setCornerRadius(26f * dp);
        cardBg.setStroke(Math.max(1, Math.round(dp)), C_LINE);
        card.setBackground(cardBg);
        card.setPadding(Math.round(30f * dp), Math.round(28f * dp),
                Math.round(30f * dp), Math.round(24f * dp));
        card.setElevation(18f * dp);
        root.addView(card, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        /* 标题 */
        TextView titleView = new TextView(act);
        titleView.setText(title == null ? "" : title);
        titleView.setTextColor(C_INK);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleView.setIncludeFontPadding(false);
        card.addView(titleView, lpMatch(0));

        /* 说明（可选） */
        if (message != null && !message.isEmpty()) {
            TextView msgView = new TextView(act);
            msgView.setText(message);
            msgView.setTextColor(C_INK2);
            msgView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            msgView.setIncludeFontPadding(false);
            msgView.setLineSpacing(Math.round(2f * dp), 1f);
            card.addView(msgView, lpMatch(Math.round(10f * dp)));
        }

        /* 输入框 */
        final EditText et = new EditText(act);
        et.setSingleLine(true);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setImeOptions(EditorInfo.IME_ACTION_DONE);
        et.setText(initial == null ? "" : initial);
        et.setSelection(et.getText().length());
        et.setHint(hint == null ? "" : hint);
        et.setTextColor(C_INK);
        et.setHintTextColor(0x66F4F4F6);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        et.setIncludeFontPadding(false);
        et.setPadding(Math.round(16f * dp), Math.round(13f * dp),
                Math.round(16f * dp), Math.round(13f * dp));
        GradientDrawable fieldBg = new GradientDrawable();
        fieldBg.setColor(C_FIELD);
        fieldBg.setCornerRadius(14f * dp);
        fieldBg.setStroke(Math.max(1, Math.round(dp)), C_FIELD_LINE);
        et.setBackground(fieldBg);
        LinearLayout.LayoutParams etLp = lpMatch(Math.round(20f * dp));
        etLp.height = LinearLayout.LayoutParams.WRAP_CONTENT;
        card.addView(et, etLp);

        /* 按钮行：取消（幽灵） + 确定（白胶囊） */
        LinearLayout btnRow = new LinearLayout(act);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp = lpMatch(Math.round(22f * dp));
        rowLp.gravity = Gravity.END;

        final TextView cancel = pillBtn(act, "取消", false);
        final TextView ok = pillBtn(act, "确定", true);
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cancelLp.setMarginEnd(Math.round(12f * dp));
        btnRow.addView(cancel, cancelLp);
        btnRow.addView(ok, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(btnRow, rowLp);

        final boolean[] done = {false};
        final Runnable confirm = new Runnable() {
            @Override
            public void run() {
                if (done[0]) return;
                done[0] = true;
                String t = et.getText() == null ? "" : et.getText().toString();
                dlg.dismiss();
                if (cb != null) cb.onResult(t);
            }
        };
        final Runnable cancelRun = new Runnable() {
            @Override
            public void run() {
                if (done[0]) return;
                done[0] = true;
                dlg.dismiss();
                if (cb != null) cb.onResult(null);
            }
        };
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirm.run();
            }
        });
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cancelRun.run();
            }
        });
        et.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE
                        || (event != null && event.getKeyCode() == android.view.KeyEvent.KEYCODE_ENTER
                        && event.getAction() == android.view.KeyEvent.ACTION_DOWN)) {
                    confirm.run();
                    return true;
                }
                return false;
            }
        });
        dlg.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                if (!done[0]) {
                    done[0] = true;
                    if (cb != null) cb.onResult(null);
                }
            }
        });

        dlg.setContentView(root);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.72f);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dlg.show();
        if (w != null) {
            int width = Math.min(Math.round(500f * dp), screenW - Math.round(32f * dp));
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        et.requestFocus();
        /* 播放器页是 Fullscreen 主题 + 沉浸式，输入法窗口有时比 220ms 更晚才 attach；
           多补两拍（只在对话框还在、输入框仍聚焦时拉起），避免要用户再点一下输入框 */
        final Runnable showIme = new Runnable() {
            @Override
            public void run() {
                try {
                    if (!dlg.isShowing() || !et.isFocused()) return;
                    InputMethodManager imm = (InputMethodManager)
                            act.getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (imm != null) imm.showSoftInput(et, InputMethodManager.SHOW_FORCED);
                } catch (Throwable ignored) {
                }
            }
        };
        et.postDelayed(showIme, 220L);
        et.postDelayed(showIme, 650L);
        et.postDelayed(showIme, 1200L);
    }

    private static LinearLayout.LayoutParams lpMatch(int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = topMargin;
        return lp;
    }

    private static TextView pillBtn(final Context ctx, String text, final boolean primary) {
        final float dp = ctx.getResources().getDisplayMetrics().density;
        final TextView b = new TextView(ctx);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setIncludeFontPadding(false);
        b.setGravity(Gravity.CENTER);
        b.setFocusable(true);
        b.setClickable(true);
        b.setPadding(Math.round(22f * dp), Math.round(10f * dp),
                Math.round(22f * dp), Math.round(10f * dp));
        styleBtn(b, primary, false);
        b.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                styleBtn((TextView) v, primary, hasFocus);
                v.animate().scaleX(hasFocus ? 1.04f : 1f).scaleY(hasFocus ? 1.04f : 1f)
                        .setDuration(120L).start();
            }
        });
        return b;
    }

    private static void styleBtn(TextView b, boolean primary, boolean focused) {
        float dp = b.getResources().getDisplayMetrics().density;
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(999f * dp);
        if (primary) {
            bg.setColor(focused ? C_PILL_FOCUS : C_PILL);
            b.setTextColor(C_PILL_INK);
        } else {
            bg.setColor(focused ? C_GHOST_FOCUS : C_GHOST);
            bg.setStroke(Math.max(1, Math.round(dp)), C_LINE);
            b.setTextColor(C_INK);
        }
        b.setBackground(bg);
    }
}
