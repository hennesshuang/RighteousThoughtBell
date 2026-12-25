package com.henry.righteousthoughtbell;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.NumberPicker;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Tabbed UI following the original app's interface design:
 * bottom tabs 全球 / 自定义 / 钟声 / 更多, light gray background,
 * white rounded cards, blue accent, yellow toggles. Simplified
 * Chinese text. All views are programmatic (no XML layouts).
 *
 * 全球: four editable Beijing-time sequences.
 * 自定义: user-added local-time alarms.
 * 钟声: manual play/stop + next scheduled sequence.
 * 更多: 12/24-hour display, battery exemption, about.
 */
public class MainActivity extends Activity {

    // Design tokens (from the reference screenshots).
    private static final int COLOR_BG = 0xFFF2F2F4;
    private static final int COLOR_CARD = 0xFFFFFFFF;
    private static final int COLOR_TEXT = 0xFF111111;
    private static final int COLOR_SECONDARY = 0xFF8A8A8E;
    private static final int COLOR_BLUE = 0xFF2E5BFF;
    private static final int COLOR_YELLOW = 0xFFF08C00; // deep orange, clear ON state
    private static final int COLOR_TRACK_OFF = 0xFF9A9AA2; // darker gray, clear OFF state
    private static final int COLOR_DIVIDER = 0xFFE6E6EA;
    private static final int COLOR_RED = 0xFFE53935;
    private static final int COLOR_PICKER_BG = 0xFFEEF0FF;

    private static String[] tabNames() {
        return new String[]{Lang.t("全球", "Global"),
                Lang.t("自定义", "Custom"), Lang.t("钟声", "Bell"),
                Lang.t("更多", "More")};
    }

    private FrameLayout contentFrame;
    private LinearLayout tabBar;
    private int currentTab = 0;
    private boolean dialogShowing;
    private EditSheet pendingSoundSheet;

    // 钟声 tab dynamic views (updated by ticker / playback listener).
    private TextView playButtonView;
    private TextView playStatusView;
    private TextView nextEventView;
    private SeekBar playProgressBar;
    private boolean progressTracking;
    private long pendingStartOffsetMs;
    private SeekBar volumeBarView;
    private TextView playProgressText;

    private final Handler handler = new Handler();
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            refreshDynamic();
            handler.postDelayed(this,
                    currentTab == 2 ? 1000L : 20000L);
        }
    };

    private boolean crashed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Lang.init(this);
        try {
            initUi();
        } catch (Throwable t) {
            showCrash(t);
        }
    }

    private void showCrash(Throwable t) {
        crashed = true;
        java.io.StringWriter sw = new java.io.StringWriter();
        t.printStackTrace(new java.io.PrintWriter(sw));
        TextView view = new TextView(this);
        view.setText(Lang.t("出错了，请截图发给 Muse:\n\n", "Something went wrong. Please screenshot this:\n\n") + sw.toString());
        view.setTextSize(13);
        view.setTextColor(COLOR_TEXT);
        view.setPadding(dp(20), dp(40), dp(20), dp(20));
        view.setTextIsSelectable(true);
        ScrollView scrollView = new ScrollView(this);
        scrollView.setBackgroundColor(Color.WHITE);
        scrollView.addView(view);
        setContentView(scrollView);
    }

    private void initUi() {

        Window window = getWindow();
        window.setStatusBarColor(COLOR_BG);
        window.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        FrameLayout rootFrame = new FrameLayout(this);
        rootFrame.setBackgroundColor(COLOR_BG);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        contentFrame = new FrameLayout(this);
        root.addView(contentFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        tabBar = buildTabBar();
        root.addView(tabBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        rootFrame.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(rootFrame);
        showTab(0);

        GongService.setStateListener(new GongService.StateListener() {
            @Override
            public void onPlayingChanged(final boolean playing) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        refreshDynamic();
                    }
                });
            }
        });

        // Notification permission is NOT requested on launch (it
        // popped repeatedly on Henry's phone and the app exited).
        // It is requested only from the 更多 page when tapped.
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (crashed) {
            return;
        }
        try {
            // Opening the app always re-asserts the schedule.
            BellScheduler.scheduleNext(this);
            if (!dialogShowing) {
                showTab(currentTab);
            }
            handler.removeCallbacks(ticker);
            handler.postDelayed(ticker, 1000L);
        } catch (Throwable t) {
            showCrash(t);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode,
                                    Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 4001 && resultCode == RESULT_OK
                && data != null && pendingSoundSheet != null) {
            Uri uri = data.getParcelableExtra(
                    android.media.RingtoneManager
                            .EXTRA_RINGTONE_PICKED_URI);
            if (uri != null) {
                pendingSoundSheet.onTonePicked(uri.toString());
                Toast.makeText(this, Lang.t("已选择提醒声音，点 ✓ 保存", "Reminder sound selected; tap ✓ to save"),
                        Toast.LENGTH_SHORT).show();
            }
        }
        pendingSoundSheet = null;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode,
                                           String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions,
                grantResults);
        if (requestCode == 3001) {
            showTab(currentTab);
        }
    }

    // Left/right swipe switches tabs. Horizontal movement is
    // intercepted once it is clearly a swipe, so cards underneath
    // do not also receive a click. The volume SeekBar area is
    // excluded so adjusting volume never switches pages.
    private float swipeDownX;
    private float swipeDownY;
    private boolean swipeTracking;
    private boolean swipeIntercepted;

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        switch (event.getActionMasked()) {
            case android.view.MotionEvent.ACTION_DOWN:
                swipeDownX = event.getX();
                swipeDownY = event.getY();
                swipeTracking = !isOnVolumeBar(event);
                swipeIntercepted = false;
                break;
            case android.view.MotionEvent.ACTION_MOVE:
                if (swipeTracking && !swipeIntercepted) {
                    float dx = event.getX() - swipeDownX;
                    float dy = event.getY() - swipeDownY;
                    if (Math.abs(dx) > dp(24)
                            && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                        swipeIntercepted = true;
                        android.view.MotionEvent cancel =
                                android.view.MotionEvent.obtain(event);
                        cancel.setAction(
                                android.view.MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(cancel);
                        cancel.recycle();
                        return true;
                    }
                }
                if (swipeIntercepted) {
                    return true;
                }
                break;
            case android.view.MotionEvent.ACTION_UP:
                if (swipeIntercepted) {
                    float dx = event.getX() - swipeDownX;
                    if (dx < -dp(60) && currentTab < tabNames().length - 1) {
                        showTab(currentTab + 1);
                    } else if (dx > dp(60) && currentTab > 0) {
                        showTab(currentTab - 1);
                    }
                    swipeTracking = false;
                    swipeIntercepted = false;
                    return true;
                }
                swipeTracking = false;
                break;
            case android.view.MotionEvent.ACTION_CANCEL:
                swipeTracking = false;
                swipeIntercepted = false;
                break;
            default:
                break;
        }
        return super.dispatchTouchEvent(event);
    }

    private boolean isOnVolumeBar(android.view.MotionEvent event) {
        if (currentTab != 2) {
            return false;
        }
        return isOnBar(event, volumeBarView)
                || isOnBar(event, playProgressBar);
    }

    private boolean isOnBar(android.view.MotionEvent event, View bar) {
        if (bar == null) {
            return false;
        }
        int[] location = new int[2];
        bar.getLocationOnScreen(location);
        float x = event.getRawX();
        float y = event.getRawY();
        return x >= location[0]
                && x <= location[0] + bar.getWidth()
                && y >= location[1] - dp(12)
                && y <= location[1] + bar.getHeight() + dp(12);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(ticker);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        GongService.setStateListener(null);
        super.onDestroy();
    }

    // ------------------------------------------------------------------
    // Tab bar
    // ------------------------------------------------------------------

    private LinearLayout buildTabBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(0xFFFFFFFF);

        View divider = new View(this);
        divider.setBackgroundColor(COLOR_DIVIDER);
        bar.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(8), dp(4), dp(8), dp(5));
        for (int i = 0; i < tabNames().length; i++) {
            final int index = i;
            LinearLayout tab = new LinearLayout(this);
            tab.setOrientation(LinearLayout.VERTICAL);
            tab.setGravity(Gravity.CENTER_HORIZONTAL);
            tab.setPadding(dp(4), dp(4), dp(4), dp(2));
            tab.setMinimumHeight(dp(44));

            FrameLayout iconWrap = new FrameLayout(this);
            TabIconView icon = new TabIconView(this, i);
            icon.setTag("icon");
            FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(
                    dp(25), dp(25), Gravity.CENTER);
            iconWrap.addView(icon, iconLp);
            tab.addView(iconWrap, new LinearLayout.LayoutParams(
                    dp(50), dp(29)));

            TextView label = new TextView(this);
            label.setTag("label");
            label.setText(tabNames()[i]);
            label.setTextSize(11);
            label.setGravity(Gravity.CENTER);
            tab.addView(label);

            tab.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showTab(index);
                }
            });
            row.addView(tab, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        bar.addView(row);
        return bar;
    }

    private void refreshTabBar() {
        LinearLayout row = (LinearLayout) tabBar.getChildAt(1);
        for (int i = 0; i < row.getChildCount(); i++) {
            LinearLayout tab = (LinearLayout) row.getChildAt(i);
            FrameLayout iconWrap = (FrameLayout) tab.getChildAt(0);
            TabIconView icon = (TabIconView) iconWrap.getChildAt(0);
            TextView label = (TextView) tab.getChildAt(1);
            boolean selected = i == currentTab;
            icon.setIconColor(selected ? COLOR_BLUE : COLOR_SECONDARY);
            label.setTextColor(selected ? COLOR_BLUE : COLOR_SECONDARY);
            if (selected) {
                GradientDrawable pill = new GradientDrawable();
                pill.setShape(GradientDrawable.RECTANGLE);
                pill.setCornerRadius(dp(17));
                pill.setColor(COLOR_PICKER_BG);
                iconWrap.setBackground(pill);
            } else {
                iconWrap.setBackground(null);
            }
        }
    }

    private void showTab(int index) {
        currentTab = index;
        refreshTabBar();
        contentFrame.removeAllViews();
        playButtonView = null;
        playStatusView = null;
        nextEventView = null;
        playProgressBar = null;
        playProgressText = null;
        volumeBarView = null;
        View page;
        switch (index) {
            case 1:
                page = buildCustomPage();
                break;
            case 2:
                page = buildBellPage();
                break;
            case 3:
                page = buildMorePage();
                break;
            default:
                page = buildGlobalPage();
                break;
        }
        contentFrame.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        refreshDynamic();
        handler.removeCallbacks(ticker);
        handler.postDelayed(ticker, 500L);
    }

    // ------------------------------------------------------------------
    // 全球 page
    // ------------------------------------------------------------------

    private View buildGlobalPage() {
        LinearLayout page = pageColumn();
        page.addView(header(Lang.t("全球发正念", "Global session"), null));
        TextView sub = text(Lang.t("按北京时间自动换算本地时间 · 点卡片可改时间", "Beijing time converted to local · Tap a card to edit"),
                13, COLOR_SECONDARY);
        sub.setPadding(dp(20), 0, dp(20), dp(6));
        page.addView(sub);

        final List<Schedule.Item> items = Store.loadGlobal(this);
        boolean use24h = Store.use24Hour(this);
        long now = System.currentTimeMillis();
        for (int i = 0; i < items.size(); i++) {
            final int index = i;
            final Schedule.Item item = items.get(i);
            long nextStart = Schedule.nextStartAfter(
                    item, now, BellScheduler.localOffsetProvider());
            String local = formatInstantTime(nextStart, null, use24h);
            String details = Lang.t("时长 ", "Length ") + item.durationMinutes + Lang.t(" 分钟 · ", " min · ")
                    + (item.advanceEnabled && item.advanceMinutes > 0
                            ? Lang.t("提前 ", "Remind ") + item.advanceMinutes + Lang.t(" 分钟提醒", " min before")
                            : Lang.t("未开启提前提醒", "No advance reminder"));
            LinearLayout card = alarmCard(
                    local,
                    Lang.t("本地时间 · 北京时间 ", "Local time · Beijing time ")
                            + formatMinute(item.startMinute, use24h),
                    details, null, item.enabled, 23,
                    new CompoundButton.OnCheckedChangeListener() {
                        @Override
                        public void onCheckedChanged(
                                CompoundButton button, boolean checked) {
                            item.enabled = checked;
                            Store.saveGlobal(MainActivity.this, items);
                            BellScheduler.scheduleNext(MainActivity.this);
                            refreshDynamic();
                        }
                    },
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            showGlobalEdit(items, index);
                        }
                    });
            page.addView(card, cardParams());
        }
        return scroll(page);
    }

    // ------------------------------------------------------------------
    // 自定义 page
    // ------------------------------------------------------------------

    private View buildCustomPage() {
        LinearLayout page = pageColumn();
        TextView addButton = circleButton("+", COLOR_BLUE, Color.WHITE, 22);
        addButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showCustomEdit(null, -1);
            }
        });
        page.addView(header(Lang.t("自定义发正念", "Custom sessions"), addButton));
        TextView sub = text(Lang.t("本地时间 · 点卡片可修改", "Local time · Tap a card to edit"), 13, COLOR_SECONDARY);
        sub.setPadding(dp(20), 0, dp(20), dp(6));
        page.addView(sub);

        final List<Schedule.Item> items = Store.loadCustom(this);
        boolean use24h = Store.use24Hour(this);
        if (items.isEmpty()) {
            LinearLayout card = card();
            TextView empty = text(Lang.t("还没有自定义时间\n点右上角 + 添加一个", "No custom times yet\nTap + at top right to add one"),
                    16, COLOR_SECONDARY);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(16), 0, dp(16));
            card.addView(empty);
            page.addView(card, cardParams());
        }
        for (int i = 0; i < items.size(); i++) {
            final int index = i;
            final Schedule.Item item = items.get(i);
            String details = Lang.t("时长 ", "Length ") + item.durationMinutes + Lang.t(" 分钟 · ", " min · ")
                    + (item.advanceEnabled && item.advanceMinutes > 0
                            ? Lang.t("提前 ", "Remind ") + item.advanceMinutes + Lang.t(" 分钟", " min")
                            : Lang.t("未开启提前提醒", "No advance reminder"));
            String note = item.label == null || item.label.length() == 0
                    ? null : item.label;
            LinearLayout card = alarmCard(
                    formatMinute(item.startMinute, use24h),
                    null, details, note, item.enabled, 30,
                    new CompoundButton.OnCheckedChangeListener() {
                        @Override
                        public void onCheckedChanged(
                                CompoundButton button, boolean checked) {
                            item.enabled = checked;
                            Store.saveCustom(MainActivity.this, items);
                            BellScheduler.scheduleNext(MainActivity.this);
                            refreshDynamic();
                        }
                    },
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            showCustomEdit(items, index);
                        }
                    });
            page.addView(card, cardParams());
        }
        return scroll(page);
    }

    // ------------------------------------------------------------------
    // 钟声 page
    // ------------------------------------------------------------------

    private View buildBellPage() {
        LinearLayout page = pageColumn();
        page.addView(header(Lang.t("钟声", "Bell"), null));

        LinearLayout card = card();
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(15), dp(12), dp(15), dp(18));

        ImageView lotusPink = new ImageView(this);
        lotusPink.setImageResource(R.drawable.lotus_pink);
        lotusPink.setScaleType(ImageView.ScaleType.FIT_CENTER);
        lotusPink.setAdjustViewBounds(true);
        card.addView(lotusPink, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(150)));

        playButtonView = new TextView(this);
        playButtonView.setGravity(Gravity.CENTER);
        playButtonView.setTextColor(Color.WHITE);
        playButtonView.setTextSize(28);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(COLOR_BLUE);
        playButtonView.setBackground(circle);
        playButtonView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleManualPlay();
            }
        });
        card.addView(playButtonView,
                new LinearLayout.LayoutParams(dp(80), dp(80)));

        playStatusView = text("", 16, COLOR_TEXT);
        playStatusView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams statusLp = wrapParams();
        statusLp.topMargin = dp(16);
        card.addView(playStatusView, statusLp);

        playProgressBar = new SeekBar(this);
        playProgressBar.setMax(1000);
        playProgressBar.setProgress(0);
        playProgressBar.setProgressTintList(
                ColorStateList.valueOf(COLOR_BLUE));
        playProgressBar.setProgressBackgroundTintList(
                ColorStateList.valueOf(COLOR_DIVIDER));
        playProgressBar.setThumbTintList(
                ColorStateList.valueOf(COLOR_BLUE));
        playProgressBar.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar bar,
                                                  int progress,
                                                  boolean fromUser) {
                        if (fromUser && playProgressText != null) {
                            long total =
                                    GongService.progressTotalMillis();
                            long elapsed = total * progress / 1000L;
                            playProgressText.setText(
                                    formatClock(elapsed) + " / "
                                            + formatClock(total));
                        }
                    }

                    @Override
                    public void onStartTrackingTouch(SeekBar bar) {
                        progressTracking = true;
                    }

                    @Override
                    public void onStopTrackingTouch(SeekBar bar) {
                        progressTracking = false;
                        long total = GongService.progressTotalMillis();
                        long target = total * bar.getProgress()
                                / 1000L;
                        if (GongService.isPlaying()) {
                            GongService.seekToSession(target);
                        } else {
                            pendingStartOffsetMs = target;
                        }
                    }
                });
        LinearLayout.LayoutParams progressLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        progressLp.topMargin = dp(12);
        card.addView(playProgressBar, progressLp);

        playProgressText = text("00:00 / 15:00", 13, COLOR_SECONDARY);
        playProgressText.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams progressTextLp = wrapParams();
        progressTextLp.topMargin = dp(6);
        card.addView(playProgressText, progressTextLp);

        page.addView(card, cardParams());

        LinearLayout nextCard = card();
        TextView nextTitle = text(Lang.t("下一次钟声", "Next bell"), 14, COLOR_SECONDARY);
        nextCard.addView(nextTitle);
        nextEventView = text("", 16, COLOR_TEXT);
        LinearLayout.LayoutParams nextLp = wrapParams();
        nextLp.topMargin = dp(6);
        nextCard.addView(nextEventView, nextLp);
        page.addView(nextCard, cardParams());

        // 统一音量
        LinearLayout volumeCard = card();
        LinearLayout volumeRow = row();
        volumeRow.addView(text(Lang.t("钟声音量", "Bell volume"), 16, COLOR_TEXT), weightParams());
        final TextView volumeValue = text(
                Store.volumePercent(this) + "%", 15, COLOR_SECONDARY);
        volumeRow.addView(volumeValue);
        volumeCard.addView(volumeRow);
        SeekBar volumeBar = new SeekBar(this);
        volumeBarView = volumeBar;
        volumeBar.setMax(100);
        volumeBar.setProgress(Store.volumePercent(this));
        volumeBar.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar bar, int progress,
                                                  boolean fromUser) {
                        volumeValue.setText(progress + "%");
                        if (fromUser) {
                            Store.setVolumePercent(MainActivity.this, progress);
                            GongService.applyVolumePercent(progress);
                        }
                    }

                    @Override
                    public void onStartTrackingTouch(SeekBar bar) {
                    }

                    @Override
                    public void onStopTrackingTouch(SeekBar bar) {
                    }
                });
        LinearLayout.LayoutParams volumeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        volumeLp.topMargin = dp(10);
        volumeCard.addView(volumeBar, volumeLp);
        page.addView(volumeCard, cardParams());

        return scroll(page);
    }

    private void toggleManualPlay() {
        Intent service = new Intent(this, GongService.class);
        if (GongService.isPlaying()) {
            service.setAction(GongService.ACTION_STOP);
            try {
                startService(service);
            } catch (Exception e) {
                startForegroundService(service);
            }
        } else {
            service.putExtra(GongService.EXTRA_DURATION_MINUTES, 0);
            service.putExtra(GongService.EXTRA_LABEL, Lang.t("手动播放", "Manual play"));
            if (pendingStartOffsetMs > 0) {
                service.putExtra(GongService.EXTRA_START_OFFSET_MS,
                        pendingStartOffsetMs);
                pendingStartOffsetMs = 0;
            }
            startForegroundService(service);
        }
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                refreshDynamic();
            }
        }, 400L);
        handler.removeCallbacks(ticker);
        handler.postDelayed(ticker, 500L);
    }

    // ------------------------------------------------------------------
    // 更多 page
    // ------------------------------------------------------------------

    private View buildMorePage() {
        LinearLayout page = pageColumn();
        page.addView(header(Lang.t("更多", "More"), null));

        // 语言
        LinearLayout langCard = card();
        langCard.addView(text(Lang.t("语言", "Language"), 16, COLOR_TEXT));
        final String[] langNames = {
                Lang.t("跟随系统", "Follow system"), "中文", "English"};
        final int langMode = Store.languageMode(this);
        for (int i = 0; i < langNames.length; i++) {
            final int mode = i;
            LinearLayout langRow = row();
            langRow.setPadding(0, dp(8), 0, dp(8));
            langRow.addView(text(langNames[i], 15, COLOR_TEXT),
                    weightParams());
            langRow.addView(text(mode == langMode ? "✓" : "",
                    16, COLOR_BLUE));
            langRow.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    if (mode != Store.languageMode(MainActivity.this)) {
                        Store.setLanguageMode(MainActivity.this, mode);
                        recreate();
                    }
                }
            });
            langCard.addView(langRow);
        }
        page.addView(langCard, cardParams());

        // 通知权限 (manual request only, never on launch)
        LinearLayout notifyCard = card();
        LinearLayout notifyRow = row();
        LinearLayout notifyTexts = column();
        notifyTexts.addView(text(Lang.t("通知权限", "Notification permission"), 16, COLOR_TEXT));
        boolean notifyGranted = Build.VERSION.SDK_INT < 33
                || checkSelfPermission(
                        Manifest.permission.POST_NOTIFICATIONS)
                        == PackageManager.PERMISSION_GRANTED;
        notifyTexts.addView(text(notifyGranted
                        ? Lang.t("已允许，提前提醒和播放通知能显示", "Allowed; reminders and playback notifications can show")
                        : Lang.t("未允许，点这里允许（提前提醒要用）", "Not allowed; tap to allow (needed for reminders)"),
                14, COLOR_SECONDARY));
        notifyRow.addView(notifyTexts, weightParams());
        notifyRow.addView(text(notifyGranted ? "✓" : "›",
                20, COLOR_SECONDARY));
        notifyCard.addView(notifyRow);
        if (!notifyGranted) {
            notifyCard.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    requestPermissions(new String[]{
                            Manifest.permission.POST_NOTIFICATIONS}, 3001);
                }
            });
        }
        page.addView(notifyCard, cardParams());

        // 时间显示
        LinearLayout timeCard = card();
        LinearLayout timeRow = row();
        LinearLayout timeTexts = column();
        timeTexts.addView(text(Lang.t("时间显示", "Time display"), 16, COLOR_TEXT));
        final TextView timeValue = text(
                Store.use24Hour(this) ? Lang.t("24 小时制", "24-hour") : Lang.t("12 小时制", "12-hour"),
                14, COLOR_SECONDARY);
        timeTexts.addView(timeValue);
        timeRow.addView(timeTexts, weightParams());
        Switch timeSwitch = yellowSwitch(Store.use24Hour(this));
        timeSwitch.setOnCheckedChangeListener(
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(
                            CompoundButton button, boolean checked) {
                        Store.setUse24Hour(MainActivity.this, checked);
                        timeValue.setText(checked ? Lang.t("24 小时制", "24-hour") : Lang.t("12 小时制", "12-hour"));
                    }
                });
        timeRow.addView(timeSwitch);
        TextView timeHint = text(Lang.t("开关打开为 24 小时制，关闭为 12 小时制", "On: 24-hour clock. Off: 12-hour clock"),
                13, COLOR_SECONDARY);
        timeCard.addView(timeRow);
        LinearLayout.LayoutParams hintLp = wrapParams();
        hintLp.topMargin = dp(6);
        timeCard.addView(timeHint, hintLp);
        page.addView(timeCard, cardParams());

        // 闹钟和提醒权限
        LinearLayout exactCard = card();
        LinearLayout exactRow = row();
        LinearLayout exactTexts = column();
        exactTexts.addView(text(Lang.t("闹钟和提醒权限", "Alarms & reminders permission"), 16, COLOR_TEXT));
        android.app.AlarmManager alarmManager =
                (android.app.AlarmManager) getSystemService(ALARM_SERVICE);
        final boolean exactGranted = Build.VERSION.SDK_INT < 31
                || alarmManager == null
                || alarmManager.canScheduleExactAlarms();
        exactTexts.addView(text(exactGranted
                        ? Lang.t("已允许，钟声能准时响", "Allowed; the bell can ring on time")
                        : Lang.t("未允许，点这里允许，不然可能不准时", "Not allowed; tap to allow, or timing may slip"),
                14, COLOR_SECONDARY));
        exactRow.addView(exactTexts, weightParams());
        exactRow.addView(text(exactGranted ? "✓" : "›",
                20, COLOR_SECONDARY));
        exactCard.addView(exactRow);
        if (!exactGranted) {
            exactCard.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    try {
                        Intent intent = new Intent(
                                Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM);
                        intent.setData(Uri.parse(
                                "package:" + getPackageName()));
                        startActivity(intent);
                    } catch (Exception e) {
                        Toast.makeText(MainActivity.this,
                                Lang.t("请在系统设置里允许本应用的闹钟和提醒", "Allow alarms & reminders for this app in system Settings"),
                                Toast.LENGTH_LONG).show();
                    }
                }
            });
        }
        page.addView(exactCard, cardParams());

        // 开机自启
        LinearLayout bootCard = card();
        LinearLayout bootRow = row();
        LinearLayout bootTexts = column();
        bootTexts.addView(text(Lang.t("开机自启", "Autostart on boot"), 16, COLOR_TEXT));
        final TextView bootValue = text(Store.bootAutostart(this)
                        ? Lang.t("已开启：重启解锁后自动恢复，不用打开 app", "On: restores after reboot once unlocked; no need to open the app")
                        : Lang.t("已关闭：重启后不会自动响，要打开一次 app", "Off: will not ring after reboot until you open the app once"),
                14, COLOR_SECONDARY);
        bootTexts.addView(bootValue);
        bootRow.addView(bootTexts, weightParams());
        Switch bootSwitch = yellowSwitch(Store.bootAutostart(this));
        bootSwitch.setOnCheckedChangeListener(
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(
                            CompoundButton button, boolean checked) {
                        Store.setBootAutostart(MainActivity.this, checked);
                        bootValue.setText(checked
                                ? Lang.t("已开启：重启解锁后自动恢复，不用打开 app", "On: restores after reboot once unlocked; no need to open the app")
                                : Lang.t("已关闭：重启后不会自动响，要打开一次 app", "Off: will not ring after reboot until you open the app once"));
                    }
                });
        bootRow.addView(bootSwitch);
        bootCard.addView(bootRow);
        page.addView(bootCard, cardParams());

        // 电池使用无限制
        LinearLayout batteryCard = card();
        LinearLayout batteryRow = row();
        LinearLayout batteryTexts = column();
        batteryTexts.addView(text(Lang.t("电池使用无限制", "Battery unrestricted"), 16, COLOR_TEXT));
        batteryTexts.addView(text(batteryExempt()
                        ? Lang.t("已设为无限制，系统不会杀掉定时", "Unrestricted; the system will not kill the schedule")
                        : Lang.t("未设置，点这里设为无限制，防被系统杀掉", "Not set; tap to set unrestricted so the system does not kill it"),
                14, COLOR_SECONDARY));
        batteryRow.addView(batteryTexts, weightParams());
        batteryRow.addView(text(batteryExempt() ? "✓" : "›",
                20, COLOR_SECONDARY));
        batteryCard.addView(batteryRow);
        if (!batteryExempt()) {
            batteryCard.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    requestBatteryExemption();
                }
            });
        }
        page.addView(batteryCard, cardParams());

        // 自启动/后台管理 (OEM phones: Xiaomi/Oppo/Vivo etc. may
        // block boot restore until allowed in system settings)
        LinearLayout oemCard = card();
        LinearLayout oemRow = row();
        LinearLayout oemTexts = column();
        oemTexts.addView(text(Lang.t("自启动与后台管理", "Autostart & background"), 16, COLOR_TEXT));
        oemTexts.addView(text(
                Lang.t("如重启后不响，把本 app 的应用自启打开、后台运行", "If it does not ring after a reboot, turn on autostart for this app and set background running to ")
                        + Lang.t("设为允许：有的手机在设置→应用里，", "allowed: on some phones this is in Settings → Apps, ")
                        + Lang.t("有的在系统自带的手机管家/安全中心→应用管理里", "on some phones it is in the built-in Phone Manager / Security Center → App management ")
                        + Lang.t("（应用信息里没有这个开关）。点这里进系统设置", "(there is no such switch in App info). Tap to open system Settings"),
                14, COLOR_SECONDARY));
        oemRow.addView(oemTexts, weightParams());
        oemRow.addView(text("›", 20, COLOR_SECONDARY));
        oemCard.addView(oemRow);
        oemCard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    Intent intent = new Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                    intent.setData(Uri.parse(
                            "package:" + getPackageName()));
                    startActivity(intent);
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this,
                            Lang.t("请在系统设置的应用管理里找本应用", "Find this app in system Settings → Apps"),
                            Toast.LENGTH_LONG).show();
                }
            }
        });
        page.addView(oemCard, cardParams());

        // 关于
        LinearLayout aboutCard = card();
        aboutCard.addView(text(Lang.t("关于", "About"), 16, COLOR_TEXT));
        TextView about = text(
                Lang.t("正念钟声 v1.0\n", "Righteous Thought Bell v1.0\n")
                        + Lang.t("全球四次按北京时间（时间可改），自动换算本地时间；", "The four global times follow Beijing time (editable) and convert to local time automatically; ")
                        + Lang.t("自定义按本地时间。到点播放 15 分钟钟声，", "Custom times use local time. The bell plays at the set time. ")
                        + Lang.t("开始前可提前提醒。\n", "An advance reminder is available.\n")
                        + Lang.t("开机自启可开关，电池建议设为无限制。\n", "Boot autostart can be toggled; battery unrestricted is recommended.\n")
                        + Lang.t("钟声音量在钟声页统一调整，静音模式下也会响。", "Unified bell volume is on the Bell page. It rings even in silent mode."),
                14, COLOR_SECONDARY);
        LinearLayout.LayoutParams aboutLp = wrapParams();
        aboutLp.topMargin = dp(6);
        aboutCard.addView(about, aboutLp);
        page.addView(aboutCard, cardParams());

        return scroll(page);
    }

    // ------------------------------------------------------------------
    // Edit sheets
    // ------------------------------------------------------------------

    private void showGlobalEdit(final List<Schedule.Item> items,
                                final int index) {
        final Schedule.Item item = items.get(index);
        final EditSheet sheet = new EditSheet(Lang.t("全球发正念设定", "Global session settings"));
        sheet.addInfoText(Lang.t("全球时间以北京时间为基准，本地时间自动换算", "Global times are anchored to Beijing time; local times convert automatically"));
        sheet.setTime(item.startMinute);
        sheet.addGlobalModeToggle(item.startMinute);
        sheet.addAdvanceCard(item.advanceEnabled, item.advanceMinutes,
                item.reminderSound, item.reminderSoundUri);
        sheet.addVolumeCard(item.volumePercent >= 0
                ? item.volumePercent : Store.volumePercent(this));

        TextView restore = text(Lang.t("恢复默认时间（", "Restore default time (")
                + formatMinute(Schedule.DEFAULT_GLOBAL_STARTS[index],
                        Store.use24Hour(this)) + "）", 16, COLOR_BLUE);
        restore.setGravity(Gravity.CENTER);
        restore.setPadding(0, dp(14), 0, dp(6));
        restore.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sheet.setGlobalBeijingTime(
                        Schedule.DEFAULT_GLOBAL_STARTS[index]);
                Toast.makeText(MainActivity.this,
                        Lang.t("已恢复默认，点右上角 ✓ 保存", "Default restored; tap ✓ at top right to save"),
                        Toast.LENGTH_SHORT).show();
            }
        });
        sheet.body.addView(restore);

        sheet.onSave = new Runnable() {
            @Override
            public void run() {
                item.startMinute = sheet.globalBeijingMinute();
                item.advanceEnabled = sheet.advanceEnabled();
                item.advanceMinutes = sheet.advanceMinutes();
                item.reminderSound = sheet.reminderSound();
                item.reminderSoundUri = sheet.reminderSoundUri();
                item.volumePercent = sheet.volumePercent();
                Store.saveGlobal(MainActivity.this, items);
                BellScheduler.scheduleNext(MainActivity.this);
                showTab(currentTab);
                Toast.makeText(MainActivity.this, Lang.t("已保存", "Saved"),
                        Toast.LENGTH_SHORT).show();
            }
        };
        sheet.show();
    }

    private void showCustomEdit(final List<Schedule.Item> existing,
                                final int index) {
        final boolean isNew = existing == null || index < 0;
        final List<Schedule.Item> items =
                isNew ? Store.loadCustom(this) : existing;
        final Schedule.Item item;
        if (isNew) {
            Calendar cal = Calendar.getInstance();
            int minute = cal.get(Calendar.HOUR_OF_DAY) * 60
                    + cal.get(Calendar.MINUTE);
            item = new Schedule.Item(
                    "custom" + System.currentTimeMillis(), false, minute);
            item.label = "";
            // New custom alarms default to no advance reminder.
            item.advanceEnabled = false;
            item.advanceMinutes = 0;
        } else {
            item = items.get(index);
        }

        final EditSheet sheet = new EditSheet(Lang.t("自定义发正念设置", "Custom session settings"));
        sheet.setTime(item.startMinute);
        sheet.addNoteCard(item.label);
        sheet.addDurationCard(item.durationMinutes);
        sheet.addAdvanceCard(item.advanceEnabled, item.advanceMinutes,
                item.reminderSound, item.reminderSoundUri);
        sheet.addVolumeCard(item.volumePercent >= 0
                ? item.volumePercent : Store.volumePercent(this));

        if (!isNew) {
            TextView delete = text(Lang.t("删除这个自定义时间", "Delete this custom time"), 16, COLOR_RED);
            delete.setGravity(Gravity.CENTER);
            delete.setPadding(0, dp(14), 0, dp(6));
            delete.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle(Lang.t("删除自定义时间？", "Delete this custom time?"))
                            .setMessage(formatMinute(item.startMinute,
                                    Store.use24Hour(MainActivity.this)))
                            .setNegativeButton(Lang.t("取消", "Cancel"), null)
                            .setPositiveButton(Lang.t("删除", "Delete"),
                                    new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(
                                                DialogInterface dialog,
                                                int which) {
                                            items.remove(index);
                                            Store.saveCustom(
                                                    MainActivity.this, items);
                                            BellScheduler.scheduleNext(
                                                    MainActivity.this);
                                            sheet.dismiss();
                                            showTab(currentTab);
                                        }
                                    })
                            .show();
                }
            });
            sheet.body.addView(delete);
        }

        sheet.onSave = new Runnable() {
            @Override
            public void run() {
                item.startMinute = sheet.timeMinute();
                item.label = sheet.noteText();
                item.durationMinutes = sheet.durationMinutes();
                item.advanceEnabled = sheet.advanceEnabled();
                item.advanceMinutes = sheet.advanceMinutes();
                item.reminderSound = sheet.reminderSound();
                item.reminderSoundUri = sheet.reminderSoundUri();
                item.volumePercent = sheet.volumePercent();
                if (isNew) {
                    items.add(item);
                }
                Store.saveCustom(MainActivity.this, items);
                BellScheduler.scheduleNext(MainActivity.this);
                showTab(currentTab);
                Toast.makeText(MainActivity.this, Lang.t("已保存", "Saved"),
                        Toast.LENGTH_SHORT).show();
            }
        };
        sheet.show();
    }

    /**
     * Bottom-sheet style editor matching the reference: X top-left,
     * title center, blue check circle top-right, wheel time picker,
     * white setting cards on light gray.
     */
    private final class EditSheet {
        final Dialog dialog;
        final LinearLayout body;
        private final NumberPicker hourPicker;
        private final NumberPicker minutePicker;
        private final NumberPicker ampmPicker; // null in 24h mode
        private final boolean picker24h;
        Runnable onSave;

        private EditText noteEdit;
        private Switch advanceSwitch;
        private LinearLayout advanceDetailsView;
        private final int[] advanceValue = {1};
        private TextView advanceValueView;
        private final int[] reminderSoundValue = {0};
        private TextView reminderSoundView;
        private final String[] REMINDER_SOUND_NAMES = {
                Lang.t("振动 + 通知", "Vibrate + notification"), Lang.t("经典（一声）", "Classic (once)"), Lang.t("滴滴（一声）", "Beep (once)"),
                Lang.t("静默通知", "Silent notification"), Lang.t("经典（三声）", "Classic (3 times)"), Lang.t("滴滴（三声）", "Beep (3 times)")};
        private final int[] REMINDER_SOUND_ORDER = {
                0, 1, 4, 2, 5, 3};
        private String reminderSoundUriValue = "";
        private final int[] durationValue = {15};
        private TextView durationValueView;

        EditSheet(String title) {
            dialog = new Dialog(MainActivity.this);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

            LinearLayout root = new LinearLayout(MainActivity.this);
            root.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(COLOR_BG);
            bg.setCornerRadii(new float[]{
                    dp(24), dp(24), dp(24), dp(24), 0, 0, 0, 0});
            root.setBackground(bg);
            root.setPadding(dp(16), dp(14), dp(16), dp(20));

            // Header: X | title | blue check
            LinearLayout headerRow = row();
            TextView close = circleButton("✕", 0xFFE9E9EE, COLOR_TEXT, 16);
            close.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dismiss();
                }
            });
            headerRow.addView(close);
            TextView titleView = text(title, 16, COLOR_TEXT);
            titleView.setGravity(Gravity.CENTER);
            titleView.setTypeface(Typeface.DEFAULT_BOLD);
            headerRow.addView(titleView, weightParams());
            TextView save = circleButton("✓", COLOR_BLUE, Color.WHITE, 18);
            save.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (onSave != null) {
                        onSave.run();
                    }
                    dismiss();
                }
            });
            headerRow.addView(save);
            root.addView(headerRow);

            body = new LinearLayout(MainActivity.this);
            body.setOrientation(LinearLayout.VERTICAL);

            // Wheel (spinner) time picker: continuous scroll,
            // no clock-dial dragging.
            picker24h = Store.use24Hour(MainActivity.this);
            LinearLayout pickerRow = row();
            pickerRow.setGravity(Gravity.CENTER);
            GradientDrawable pickerBg = new GradientDrawable();
            pickerBg.setColor(COLOR_PICKER_BG);
            pickerBg.setCornerRadius(dp(18));
            pickerRow.setBackground(pickerBg);
            pickerRow.setPadding(dp(12), dp(10), dp(12), dp(10));

            if (picker24h) {
                ampmPicker = null;
            } else {
                ampmPicker = new NumberPicker(MainActivity.this);
                ampmPicker.setMinValue(0);
                ampmPicker.setMaxValue(1);
                ampmPicker.setDisplayedValues(
                        new String[]{Lang.t("上午", "AM"), Lang.t("下午", "PM")});
                ampmPicker.setWrapSelectorWheel(false);
                ampmPicker.setDescendantFocusability(
                        ViewGroup.FOCUS_BLOCK_DESCENDANTS);
                pickerRow.addView(ampmPicker,
                        new LinearLayout.LayoutParams(
                                0, dp(170), 1f));
            }

            hourPicker = new NumberPicker(MainActivity.this);
            hourPicker.setMinValue(picker24h ? 0 : 1);
            hourPicker.setMaxValue(picker24h ? 23 : 12);
            hourPicker.setWrapSelectorWheel(true);
            hourPicker.setDescendantFocusability(
                    ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            hourPicker.setFormatter(new NumberPicker.Formatter() {
                @Override
                public String format(int value) {
                    return String.format(Locale.CHINA, "%02d", value);
                }
            });
            pickerRow.addView(hourPicker,
                    new LinearLayout.LayoutParams(0, dp(170), 1f));

            TextView colon = text(":", 22, COLOR_TEXT);
            colon.setGravity(Gravity.CENTER);
            pickerRow.addView(colon,
                    new LinearLayout.LayoutParams(dp(20), dp(170)));

            minutePicker = new NumberPicker(MainActivity.this);
            minutePicker.setMinValue(0);
            minutePicker.setMaxValue(59);
            minutePicker.setWrapSelectorWheel(true);
            minutePicker.setDescendantFocusability(
                    ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            minutePicker.setFormatter(new NumberPicker.Formatter() {
                @Override
                public String format(int value) {
                    return String.format(Locale.CHINA, "%02d", value);
                }
            });
            pickerRow.addView(minutePicker,
                    new LinearLayout.LayoutParams(0, dp(170), 1f));
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                hourPicker.setTextSize(dp(30));
                minutePicker.setTextSize(dp(30));
                if (ampmPicker != null) {
                    ampmPicker.setTextSize(dp(22));
                }
            }

            LinearLayout.LayoutParams pickerLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            pickerLp.topMargin = dp(14);
            body.addView(pickerRow, pickerLp);

            ScrollView scrollView = new ScrollView(MainActivity.this);
            scrollView.addView(body);
            root.addView(scrollView, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));

            dialog.setContentView(root);
            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(
                        new ColorDrawable(Color.TRANSPARENT));
                window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                window.setGravity(Gravity.BOTTOM);
            }
            dialog.setOnDismissListener(
                    new DialogInterface.OnDismissListener() {
                        @Override
                        public void onDismiss(DialogInterface d) {
                            dialogShowing = false;
                        }
                    });
        }

        void show() {
            dialogShowing = true;
            dialog.show();
        }

        void dismiss() {
            dialog.dismiss();
        }

        private boolean editLocal;
        private TextView beijingModeButton;
        private TextView localModeButton;

        private int localOffsetMinutes() {
            return TimeZone.getDefault()
                    .getOffset(System.currentTimeMillis()) / 60000;
        }

        private int beijingToLocalMinute(int beijingMinute) {
            int local = beijingMinute + localOffsetMinutes() - 8 * 60;
            return ((local % 1440) + 1440) % 1440;
        }

        private int localToBeijingMinute(int localMinute) {
            int beijing = localMinute - localOffsetMinutes() + 8 * 60;
            return ((beijing % 1440) + 1440) % 1440;
        }

        void addGlobalModeToggle(final int beijingMinute) {
            LinearLayout toggleRow = row();
            beijingModeButton = modeButton(Lang.t("按北京时间改", "Edit in Beijing time"));
            localModeButton = modeButton(Lang.t("按本地时间改", "Edit in local time"));
            beijingModeButton.setOnClickListener(
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            if (editLocal) {
                                editLocal = false;
                                setTime(localToBeijingMinute(timeMinute()));
                                refreshModeButtons();
                            }
                        }
                    });
            localModeButton.setOnClickListener(
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            if (!editLocal) {
                                editLocal = true;
                                setTime(beijingToLocalMinute(timeMinute()));
                                refreshModeButtons();
                            }
                        }
                    });
            LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(
                    0, dp(38), 1f);
            leftLp.rightMargin = dp(8);
            toggleRow.addView(beijingModeButton, leftLp);
            toggleRow.addView(localModeButton,
                    new LinearLayout.LayoutParams(0, dp(38), 1f));
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.topMargin = dp(12);
            body.addView(toggleRow, 0, rowLp);
            refreshModeButtons();
        }

        private TextView modeButton(String label) {
            TextView button = text(label, 14, COLOR_TEXT);
            button.setGravity(Gravity.CENTER);
            return button;
        }

        private void refreshModeButtons() {
            styleModeButton(beijingModeButton, !editLocal);
            styleModeButton(localModeButton, editLocal);
        }

        private void styleModeButton(TextView button, boolean selected) {
            if (button == null) {
                return;
            }
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(19));
            bg.setColor(selected ? COLOR_BLUE : 0xFFE9E9EE);
            button.setBackground(bg);
            button.setTextColor(selected ? Color.WHITE : COLOR_TEXT);
        }

        void setGlobalBeijingTime(int beijingMinute) {
            setTime(editLocal
                    ? beijingToLocalMinute(beijingMinute) : beijingMinute);
        }

        int globalBeijingMinute() {
            return editLocal
                    ? localToBeijingMinute(timeMinute()) : timeMinute();
        }

        void addInfoText(String info) {
            TextView view = text(info, 14, COLOR_SECONDARY);
            view.setPadding(dp(4), dp(14), 0, 0);
            body.addView(view, 1);
        }

        void setTime(int minuteOfDay) {
            int hour = minuteOfDay / 60;
            if (picker24h) {
                hourPicker.setValue(hour);
            } else {
                if (ampmPicker != null) {
                    ampmPicker.setValue(hour < 12 ? 0 : 1);
                }
                int hour12 = hour % 12;
                hourPicker.setValue(hour12 == 0 ? 12 : hour12);
            }
            minutePicker.setValue(minuteOfDay % 60);
        }

        int timeMinute() {
            int hour;
            if (picker24h) {
                hour = hourPicker.getValue();
            } else {
                int hour12 = hourPicker.getValue() % 12;
                boolean pm = ampmPicker != null
                        && ampmPicker.getValue() == 1;
                hour = hour12 + (pm ? 12 : 0);
            }
            return hour * 60 + minutePicker.getValue();
        }

        void addNoteCard(String note) {
            body.addView(sectionLabel(Lang.t("备注", "Note")));
            LinearLayout card = card();
            noteEdit = new EditText(MainActivity.this);
            noteEdit.setHint(Lang.t("备注：（空）", "Note: (empty)"));
            noteEdit.setText(note == null ? "" : note);
            noteEdit.setTextSize(16);
            noteEdit.setTextColor(COLOR_TEXT);
            noteEdit.setHintTextColor(COLOR_SECONDARY);
            noteEdit.setBackground(null);
            noteEdit.setInputType(InputType.TYPE_CLASS_TEXT);
            noteEdit.setSingleLine(true);
            card.addView(noteEdit);
            body.addView(card, sheetCardParams());
        }

        String noteText() {
            return noteEdit == null ? "" : noteEdit.getText().toString().trim();
        }

        void addDurationCard(int durationMinutes) {
            durationValue[0] = durationMinutes;
            LinearLayout card = card();
            LinearLayout rowView = row();
            LinearLayout texts = column();
            texts.addView(text(Lang.t("发正念时长", "Session length"), 16, COLOR_TEXT));
            durationValueView = text(durationValue[0] + Lang.t(" 分钟", " min"),
                    14, COLOR_SECONDARY);
            texts.addView(durationValueView);
            rowView.addView(texts, weightParams());
            rowView.addView(stepperButton("−", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    durationValue[0] = Math.max(5, durationValue[0] - 5);
                    durationValueView.setText(durationValue[0] + Lang.t(" 分钟", " min"));
                }
            }));
            rowView.addView(stepperButton("+", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    durationValue[0] = Math.min(120, durationValue[0] + 5);
                    durationValueView.setText(durationValue[0] + Lang.t(" 分钟", " min"));
                }
            }));
            card.addView(rowView);
            LinearLayout.LayoutParams lp = sheetCardParams();
            lp.topMargin = dp(14);
            body.addView(card, lp);
        }

        int durationMinutes() {
            return durationValue[0];
        }

        private final int[] volumeValue = {100};

        void addVolumeCard(int percent) {
            volumeValue[0] = Math.max(0, Math.min(100, percent));
            LinearLayout card = card();
            LinearLayout rowView = row();
            rowView.addView(text(Lang.t("音量", "Volume"), 16, COLOR_TEXT),
                    weightParams());
            final TextView valueView = text(
                    volumeValue[0] + "%", 15, COLOR_SECONDARY);
            rowView.addView(valueView);
            card.addView(rowView);
            SeekBar bar = new SeekBar(MainActivity.this);
            bar.setMax(100);
            bar.setProgress(volumeValue[0]);
            bar.setProgressTintList(
                    ColorStateList.valueOf(COLOR_BLUE));
            bar.setThumbTintList(ColorStateList.valueOf(COLOR_BLUE));
            bar.setOnSeekBarChangeListener(
                    new SeekBar.OnSeekBarChangeListener() {
                        @Override
                        public void onProgressChanged(SeekBar seekBar,
                                                      int progress,
                                                      boolean fromUser) {
                            volumeValue[0] = progress;
                            valueView.setText(progress + "%");
                        }

                        @Override
                        public void onStartTrackingTouch(SeekBar seekBar) {
                        }

                        @Override
                        public void onStopTrackingTouch(SeekBar seekBar) {
                        }
                    });
            LinearLayout.LayoutParams barLp =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            barLp.topMargin = dp(8);
            card.addView(bar, barLp);
            TextView note = text(
                    Lang.t("音量设置同时控制“发正念钟声”与“提醒声音”。", "Volume controls both the bell and the reminder sound.")
                            + Lang.t("此音量设置仅适用于当前发正念时段，", "This volume applies only to the current session.")
                            + Lang.t("并不影响其他时段。", " It does not affect other sessions."),
                    13, COLOR_SECONDARY);
            LinearLayout.LayoutParams noteLp = wrapParams();
            noteLp.topMargin = dp(8);
            card.addView(note, noteLp);
            body.addView(card, sheetCardParams());
        }

        int volumePercent() {
            return volumeValue[0];
        }

        void addAdvanceCard(boolean enabled, int minutes,
                            int reminderSound, String reminderSoundUri) {
            advanceValue[0] = minutes;
            reminderSoundValue[0] = reminderSound;
            reminderSoundUriValue = reminderSoundUri == null
                    ? "" : reminderSoundUri;
            body.addView(sectionLabel(Lang.t("提醒设定", "Reminder")));
            LinearLayout card = card();

            LinearLayout rowView = row();
            TextView label = text(Lang.t("在发正念前提醒", "Remind before session"), 16, COLOR_TEXT);
            rowView.addView(label, weightParams());
            advanceSwitch = yellowSwitch(enabled && minutes > 0);
            advanceSwitch.setOnCheckedChangeListener(
                    new CompoundButton.OnCheckedChangeListener() {
                        @Override
                        public void onCheckedChanged(
                                CompoundButton button, boolean checked) {
                            if (checked && advanceValue[0] == 0) {
                                advanceValue[0] = 1;
                                if (advanceValueView != null) {
                                    advanceValueView.setText(Lang.t("1 分钟", "1 min"));
                                }
                            }
                            if (advanceDetailsView != null) {
                                advanceDetailsView.setVisibility(
                                        checked ? View.VISIBLE
                                                : View.GONE);
                            }
                        }
                    });
            rowView.addView(advanceSwitch);
            card.addView(rowView);

            advanceDetailsView = column();
            advanceDetailsView.setVisibility(
                    advanceSwitch.isChecked()
                            ? View.VISIBLE : View.GONE);
            card.addView(advanceDetailsView);

            View divider = new View(MainActivity.this);
            divider.setBackgroundColor(COLOR_DIVIDER);
            LinearLayout.LayoutParams dividerLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
            dividerLp.topMargin = dp(12);
            dividerLp.bottomMargin = dp(12);
            advanceDetailsView.addView(divider, dividerLp);

            LinearLayout amountRow = row();
            LinearLayout texts = column();
            texts.addView(text(Lang.t("提前量", "Advance"), 16, COLOR_TEXT));
            advanceValueView = text(advanceValue[0] + Lang.t(" 分钟", " min"),
                    14, COLOR_SECONDARY);
            texts.addView(advanceValueView);
            amountRow.addView(texts, weightParams());
            amountRow.addView(stepperButton("−", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    advanceValue[0] = Math.max(0, advanceValue[0] - 1);
                    advanceValueView.setText(advanceValue[0] + Lang.t(" 分钟", " min"));
                    if (advanceValue[0] == 0 && advanceSwitch != null) {
                        advanceSwitch.setChecked(false);
                    }
                }
            }));
            amountRow.addView(stepperButton("+", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    advanceValue[0] = Math.min(30, advanceValue[0] + 1);
                    advanceValueView.setText(advanceValue[0] + Lang.t(" 分钟", " min"));
                    if (advanceValue[0] > 0 && advanceSwitch != null
                            && !advanceSwitch.isChecked()) {
                        advanceSwitch.setChecked(true);
                    }
                }
            }));
            advanceDetailsView.addView(amountRow);

            View divider2 = new View(MainActivity.this);
            divider2.setBackgroundColor(COLOR_DIVIDER);
            LinearLayout.LayoutParams divider2Lp =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
            divider2Lp.topMargin = dp(12);
            divider2Lp.bottomMargin = dp(12);
            advanceDetailsView.addView(divider2, divider2Lp);

            TextView soundTitle = text(Lang.t("提醒声音", "Reminder sound"), 16, COLOR_TEXT);
            advanceDetailsView.addView(soundTitle);
            final TextView[] radioViews = new TextView[6];
            for (int i = 0; i < REMINDER_SOUND_ORDER.length; i++) {
                final int option = REMINDER_SOUND_ORDER[i];
                final int rowIndex = i;
                LinearLayout optionRow = row();
                optionRow.setPadding(dp(4), dp(10), dp(4), dp(10));
                TextView radio = text(
                        option == reminderSoundValue[0]
                                ? "◉" : "○",
                        18, option == reminderSoundValue[0]
                                ? COLOR_BLUE : COLOR_SECONDARY);
                radioViews[rowIndex] = radio;
                optionRow.addView(radio);
                TextView name = text(REMINDER_SOUND_NAMES[option],
                        16, COLOR_TEXT);
                LinearLayout.LayoutParams nameLp = weightParams();
                nameLp.leftMargin = dp(12);
                optionRow.addView(name, nameLp);
                if (option == 1 || option == 2
                        || option == 4 || option == 5) {
                    optionRow.addView(text(Lang.t("试听", "Preview"), 13, COLOR_SECONDARY));
                }
                optionRow.setOnClickListener(
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                reminderSoundValue[0] = option;
                                for (int j = 0;
                                     j < radioViews.length; j++) {
                                    boolean selected =
                                            REMINDER_SOUND_ORDER[j]
                                                    == option;
                                    radioViews[j].setText(
                                            selected ? "◉" : "○");
                                    radioViews[j].setTextColor(
                                            selected
                                                    ? COLOR_BLUE
                                                    : COLOR_SECONDARY);
                                }
                                previewReminderTone(option);
                            }
                        });
                advanceDetailsView.addView(optionRow);
                if (rowIndex < REMINDER_SOUND_ORDER.length - 1) {
                    View optDivider = new View(MainActivity.this);
                    optDivider.setBackgroundColor(COLOR_DIVIDER);
                    advanceDetailsView.addView(optDivider,
                            new LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    dp(1)));
                }
            }
            body.addView(card, sheetCardParams());
        }

        private android.media.MediaPlayer previewPlayer;

        private int previewRepeatsLeft;

        private void previewReminderTone(int option) {
            if (option != 1 && option != 2
                    && option != 4 && option != 5) {
                return;
            }
            previewRepeatsLeft = (option == 4 || option == 5) ? 3 : 1;
            try {
                if (previewPlayer != null) {
                    previewPlayer.release();
                }
                previewPlayer = android.media.MediaPlayer.create(
                        MainActivity.this,
                        (option == 1 || option == 4)
                                ? R.raw.reminder_classic
                                : R.raw.reminder_didi);
                if (previewPlayer != null) {
                    previewPlayer.setOnCompletionListener(
                            new android.media.MediaPlayer
                                    .OnCompletionListener() {
                                @Override
                                public void onCompletion(
                                        android.media.MediaPlayer mp) {
                                    previewRepeatsLeft--;
                                    if (previewRepeatsLeft > 0) {
                                        try {
                                            mp.seekTo(0);
                                            mp.start();
                                        } catch (Exception ignored) {
                                        }
                                    }
                                }
                            });
                }
                if (previewPlayer != null) {
                    float volume = volumeValue[0] / 100f;
                    previewPlayer.setVolume(volume, volume);
                    previewPlayer.start();
                }
            } catch (Exception ignored) {
            }
        }

        int reminderSound() {
            return reminderSoundValue[0];
        }

        String reminderSoundUri() {
            return reminderSoundUriValue;
        }

        void openTonePicker() {
            pendingSoundSheet = this;
            Intent intent = new Intent(
                    android.media.RingtoneManager
                            .ACTION_RINGTONE_PICKER);
            intent.putExtra(android.media.RingtoneManager
                    .EXTRA_RINGTONE_TYPE,
                    android.media.RingtoneManager.TYPE_NOTIFICATION);
            intent.putExtra(android.media.RingtoneManager
                    .EXTRA_RINGTONE_TITLE, Lang.t("选择提醒声音", "Choose reminder sound"));
            intent.putExtra(android.media.RingtoneManager
                    .EXTRA_RINGTONE_SHOW_DEFAULT, true);
            intent.putExtra(android.media.RingtoneManager
                    .EXTRA_RINGTONE_SHOW_SILENT, false);
            if (reminderSoundUriValue.length() > 0) {
                intent.putExtra(android.media.RingtoneManager
                        .EXTRA_RINGTONE_EXISTING_URI,
                        Uri.parse(reminderSoundUriValue));
            }
            try {
                startActivityForResult(intent, 4001);
            } catch (Exception e) {
                Toast.makeText(MainActivity.this,
                        Lang.t("打不开系统提示音选择", "Could not open the system tone picker"),
                        Toast.LENGTH_LONG).show();
            }
        }

        void onTonePicked(String uri) {
            reminderSoundUriValue = uri;
            reminderSoundValue[0] = 1;
            if (reminderSoundView != null) {
                reminderSoundView.setText(
                        REMINDER_SOUND_NAMES[1] + "  ›");
            }
        }

        void setAdvance(boolean enabled, int minutes) {
            if (advanceSwitch != null) {
                advanceSwitch.setChecked(enabled);
            }
            advanceValue[0] = minutes;
            if (advanceValueView != null) {
                advanceValueView.setText(minutes + Lang.t(" 分钟", " min"));
            }
        }

        boolean advanceEnabled() {
            return advanceSwitch != null && advanceSwitch.isChecked();
        }

        int advanceMinutes() {
            return advanceValue[0];
        }

        private TextView sectionLabel(String label) {
            TextView view = text(label, 14, COLOR_SECONDARY);
            view.setPadding(dp(4), dp(18), 0, dp(8));
            return view;
        }

        private LinearLayout.LayoutParams sheetCardParams() {
            return new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    // ------------------------------------------------------------------
    // Shared view builders
    // ------------------------------------------------------------------

    private LinearLayout pageColumn() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(0, dp(10), 0, dp(20));
        return page;
    }

    private ScrollView scroll(View content) {
        ScrollView scrollView = new ScrollView(this);
        scrollView.setBackgroundColor(Color.TRANSPARENT);
        scrollView.addView(content);
        return scrollView;
    }

    private LinearLayout header(String title, View rightButton) {
        LinearLayout header = row();
        header.setPadding(dp(18), dp(10), dp(18), dp(4));
        TextView titleView = text(title, 25, COLOR_TEXT);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(titleView, weightParams());
        if (Lang.t("钟声", "Bell").equals(title)) {
            // 钟声 page already has the pink lotus; no white lotus here.
            if (rightButton != null) {
                header.addView(rightButton);
            }
            return header;
        }
        ImageView lotus = new ImageView(this);
        lotus.setImageResource(R.drawable.lotus_white);
        lotus.setScaleType(ImageView.ScaleType.FIT_CENTER);
        GradientDrawable lotusBg = new GradientDrawable();
        lotusBg.setShape(GradientDrawable.OVAL);
        lotusBg.setColor(0xFFFFF3D6);
        lotus.setBackground(lotusBg);
        lotus.setPadding(dp(4), dp(4), dp(4), dp(4));
        LinearLayout.LayoutParams lotusLp =
                new LinearLayout.LayoutParams(dp(46), dp(46));
        lotusLp.rightMargin = dp(8);
        header.addView(lotus, lotusLp);
        if (rightButton != null) {
            header.addView(rightButton);
        }
        return header;
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(COLOR_CARD);
        bg.setCornerRadius(dp(15));
        card.setBackground(bg);
        card.setPadding(dp(15), dp(11), dp(15), dp(11));
        return card;
    }

    private LinearLayout.LayoutParams cardParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(14);
        lp.rightMargin = dp(14);
        lp.topMargin = dp(8);
        return lp;
    }

    private LinearLayout alarmCard(String bigTime, String secondary,
                                   String details, String note,
                                   boolean enabled, int bigSp,
                                   CompoundButton.OnCheckedChangeListener
                                           toggleListener,
                                   View.OnClickListener clickListener) {
        LinearLayout card = card();
        LinearLayout topRow = row();
        LinearLayout texts = column();
        TextView timeView = text(bigTime, bigSp, COLOR_TEXT);
        texts.addView(timeView);
        if (secondary != null) {
            texts.addView(text(secondary, 13, COLOR_SECONDARY));
        }
        topRow.addView(texts, weightParams());
        Switch toggle = yellowSwitch(enabled);
        toggle.setOnCheckedChangeListener(toggleListener);
        topRow.addView(toggle);
        card.addView(topRow);

        TextView detailsView = text(details, 13, COLOR_SECONDARY);
        LinearLayout.LayoutParams detailsLp = wrapParams();
        detailsLp.topMargin = dp(4);
        card.addView(detailsView, detailsLp);
        if (note != null) {
            TextView noteView = text(note, 14, COLOR_TEXT);
            LinearLayout.LayoutParams noteLp = wrapParams();
            noteLp.topMargin = dp(4);
            card.addView(noteView, noteLp);
        }
        card.setOnClickListener(clickListener);
        return card;
    }

    private TextView circleButton(String glyph, int bgColor, int textColor,
                                  int textSizeSp) {
        TextView button = new TextView(this);
        button.setText(glyph);
        button.setTextSize(textSizeSp);
        button.setTextColor(textColor);
        button.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(bgColor);
        button.setBackground(bg);
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        return button;
    }

    private TextView stepperButton(String glyph,
                                   View.OnClickListener listener) {
        TextView button = circleButton(glyph, 0xFFE9E9EE, COLOR_TEXT, 18);
        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(dp(40), dp(40));
        lp.leftMargin = dp(10);
        button.setLayoutParams(lp);
        button.setOnClickListener(listener);
        return button;
    }

    private Switch yellowSwitch(boolean checked) {
        Switch toggle = new Switch(this);
        toggle.setChecked(checked);
        toggle.setShowText(false);
        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{-android.R.attr.state_checked}};
        toggle.setTrackTintList(new ColorStateList(states,
                new int[]{COLOR_YELLOW, COLOR_TRACK_OFF}));
        toggle.setThumbTintList(new ColorStateList(states,
                new int[]{Color.WHITE, Color.WHITE}));
        return toggle;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private TextView text(String value, int sizeSp, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sizeSp);
        view.setTextColor(color);
        return view;
    }

    private LinearLayout.LayoutParams weightParams() {
        return new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    private LinearLayout.LayoutParams wrapParams() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics());
    }

    // ------------------------------------------------------------------
    // Dynamic refresh + formatting
    // ------------------------------------------------------------------

    private void refreshDynamic() {
        if (playButtonView != null) {
            boolean playing = GongService.isPlaying();
            playButtonView.setText(playing ? "■" : "▶");
            if (playStatusView != null) {
                playStatusView.setText(playing ? Lang.t("播放中，点按停止", "Playing; tap to stop") : Lang.t("播放钟声", "Play bell"));
            }
        }
        if (playProgressBar != null) {
            long elapsed = GongService.progressElapsedMillis();
            long total = GongService.progressTotalMillis();
            if (!progressTracking) {
                playProgressBar.setProgress(total > 0
                        ? (int) (elapsed * 1000L / total) : 0);
            }
            if (playProgressText != null && !progressTracking) {
                playProgressText.setText(formatClock(elapsed)
                        + " / " + formatClock(total));
            }
        }
        if (nextEventView != null) {
            Schedule.Event next = BellScheduler.nextEvent(
                    this, System.currentTimeMillis(), false);
            if (next == null || next.actions.isEmpty()) {
                nextEventView.setText(Lang.t("没有开启的钟声\n", "No bell is turned on\n")
                        + Lang.t("在全球或自定义页打开至少一个", "Turn on at least one on the Global or Custom page"));
            } else {
                Schedule.Action action = next.actions.get(0);
                String label = action.item.label == null
                        || action.item.label.length() == 0
                        ? (action.item.global ? Lang.t("全球发正念", "Global session") : Lang.t("自定义发正念", "Custom sessions"))
                        : Lang.displayLabel(action.item.label);
                boolean use24h = Store.use24Hour(this);
                nextEventView.setText(label + "\n"
                        + Lang.t("本地时间 ", "Local time ")
                        + formatInstant(next.timeMillis, null, use24h)
                        + Lang.t("\n北京时间 ", "\nBeijing time ")
                        + formatInstant(next.timeMillis,
                                TimeZone.getTimeZone("Asia/Shanghai"),
                                use24h));
            }
        }
    }

    private String formatClock(long millis) {
        long seconds = millis / 1000L;
        return String.format(Locale.CHINA, "%02d:%02d",
                seconds / 60, seconds % 60);
    }

    private String formatMinute(int minuteOfDay, boolean use24h) {
        int hour = minuteOfDay / 60;
        int minute = minuteOfDay % 60;
        if (use24h) {
            return String.format(Locale.CHINA, "%02d:%02d", hour, minute);
        }
        String period = hour < 12 ? Lang.t("上午", "AM") : Lang.t("下午", "PM");
        int hour12 = hour % 12;
        if (hour12 == 0) {
            hour12 = 12;
        }
        String hm = hour12 + ":"
                + String.format(Locale.CHINA, "%02d", minute);
        return Lang.EN ? hm + " " + period : period + " " + hm;
    }

    private String formatInstantTime(long epochMillis, TimeZone zone,
                                     boolean use24h) {
        String pattern = use24h ? "HH:mm" : "a h:mm";
        SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.CHINA);
        if (zone != null) {
            format.setTimeZone(zone);
        }
        return format.format(new Date(epochMillis));
    }

    private String formatInstant(long epochMillis, TimeZone zone,
                                 boolean use24h) {
        String pattern = use24h ? "MM-dd HH:mm" : "MM-dd a h:mm";
        SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.CHINA);
        if (zone != null) {
            format.setTimeZone(zone);
        }
        String result = format.format(new Date(epochMillis));
        // Locale.CHINA renders AM/PM as 上午/下午 already; keep as is.
        return result;
    }

    // ------------------------------------------------------------------
    // Battery exemption
    // ------------------------------------------------------------------

    private boolean batteryExempt() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    private void requestBatteryExemption() {
        try {
            Intent intent = new Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception e) {
            try {
                startActivity(new Intent(
                        Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Exception ignored) {
                Toast.makeText(this, Lang.t("请在系统设置里把本应用电池设为不受限制", "Set this app's battery to unrestricted in system Settings"),
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    // ------------------------------------------------------------------
    // Tab icons, drawn with Canvas (own drawings, no copied assets)
    // ------------------------------------------------------------------

    private final class TabIconView extends View {
        private final int type;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        TabIconView(android.content.Context context, int type) {
            super(context);
            this.type = type;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2));
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        void setIconColor(int color) {
            paint.setColor(color);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            float cx = w / 2f;
            float cy = h / 2f;
            float r = Math.min(w, h) * 0.38f;
            switch (type) {
                case 0: // 全球: globe
                    canvas.drawCircle(cx, cy, r, paint);
                    canvas.drawOval(new RectF(cx - r * 0.45f, cy - r,
                            cx + r * 0.45f, cy + r), paint);
                    canvas.drawLine(cx - r, cy, cx + r, cy, paint);
                    break;
                case 1: // 自定义: plus in rounded square
                    canvas.drawRoundRect(new RectF(cx - r, cy - r,
                            cx + r, cy + r), dp(5), dp(5), paint);
                    canvas.drawLine(cx - r * 0.45f, cy, cx + r * 0.45f, cy,
                            paint);
                    canvas.drawLine(cx, cy - r * 0.45f, cx, cy + r * 0.45f,
                            paint);
                    break;
                case 2: // 钟声: play in circle
                    canvas.drawCircle(cx, cy, r, paint);
                    Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
                    fill.setStyle(Paint.Style.FILL);
                    fill.setColor(paint.getColor());
                    android.graphics.Path triangle =
                            new android.graphics.Path();
                    triangle.moveTo(cx - r * 0.32f, cy - r * 0.45f);
                    triangle.lineTo(cx - r * 0.32f, cy + r * 0.45f);
                    triangle.lineTo(cx + r * 0.5f, cy);
                    triangle.close();
                    canvas.drawPath(triangle, fill);
                    break;
                default: // 更多: three dots
                    Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
                    dot.setStyle(Paint.Style.FILL);
                    dot.setColor(paint.getColor());
                    float dotR = Math.max(2f, dp(3) * 0.8f);
                    canvas.drawCircle(cx - r * 0.7f, cy, dotR, dot);
                    canvas.drawCircle(cx, cy, dotR, dot);
                    canvas.drawCircle(cx + r * 0.7f, cy, dotR, dot);
                    break;
            }
        }
    }
}
