package org.ungoogled.gmail;

import android.app.Activity;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.app.Application;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Choreographer;
import android.view.ViewGroup.MarginLayoutParams;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileWriter;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

/**
 * BOS floating Liquid Glass bottom bar (Gmail variant; the Maps variant is
 * the same code with its own tab labels in org.ungoogled.ui.GlassBar).
 *
 * Restyles the app's own bottom navigation bar into a floating translucent
 * capsule, Telegram-style like the approved YouTube bar: side and bottom
 * margins, fully rounded shape, hairline edge highlight, elevation. Icons,
 * labels, badges and click handling are the app's own and stay untouched.
 *
 * Detection is by what the bar is, not what it is called:
 *  1. A BottomNavigationView / NavigationBarView in the bottom region.
 *  2. Any bottom container whose descendants carry at least two tab labels.
 * Device dumps (2026-12-21) prove Gmail hub_tabs_nav and Maps
 * bottom_nav are real BottomNavigationViews (composeViews=0), so the
 * capsule is the real bar itself: margins, background and clip only.
 * No overlay follows it; native hide/show translation stays untouched.
 * If no bar exists (Gmail without Chat/Meet tabs) this is a graceful no-op.
 *
 * Honest blur limit: true backdrop blur inside another app's view tree has
 * no platform API here, so the capsule uses a translucent tint; content
 * shows through the margins and faintly through the capsule itself.
 *
 * Privacy: view properties only. No network, no analytics, no identifiers,
 * no permissions. The optional diagnostic dump (separate patch, off by
 * default) writes the bottom-area view hierarchy to a local file only.
 */
public final class GlassBar {
    private static final String OVERLAY_TAG = "bos.glass.capsule";
    private static final String[] LABELS = {"mail", "chat", "meet", "пошта", "почта", "чат"};
    private static final String DUMP_FILE = "gmail-glass-dump.txt";
    private static final WeakHashMap<Activity, Boolean> LISTENING = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Long> LAST_APPLY = new WeakHashMap<>();
    private static final WeakHashMap<View, Boolean> STYLED = new WeakHashMap<>();
    private static final WeakHashMap<View, Boolean> STYLED_NIGHT = new WeakHashMap<>();
    private static final WeakHashMap<View, Boolean> LIFTED = new WeakHashMap<>();
    private static final WeakHashMap<Activity, java.util.List<WeakReference<View>>> COMPOSE_VIEWS = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Integer> LAST_PILL_TOP = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Long> LAST_MOVE_AT = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Boolean> FRAME_LOOP = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Long> SETTLE_TOKEN = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Boolean> TRACKING = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Boolean> LAST_NIGHT = new WeakHashMap<>();
    /** Fixed capsule geometry per activity: measured once at rest, never
     *  follows live semantics bounds during scroll (they lag/stale). */
    private static final WeakHashMap<Activity, int[]> FIXED = new WeakHashMap<>();
    private static final WeakHashMap<Activity, int[]> PENDING = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Long> PENDING_AT = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Boolean> SHOWN = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Long> LAST_REST = new WeakHashMap<>();
    private static final WeakHashMap<Activity, View> STYLED_BAR = new WeakHashMap<>();
    private static final WeakHashMap<Activity, String> LAST_DUMP = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Long> LAST_DUMP_AT = new WeakHashMap<>();
    private static final WeakHashMap<View, android.graphics.drawable.Drawable> OUR_BG =
            new WeakHashMap<>();
    private static boolean installed;
    private static boolean applying;
    private static final List<Rect> ITEMS = new ArrayList<>();
    private static final Rect SELECTED = new Rect();
    private static final WeakHashMap<Activity, Boolean> AI_DONE = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Integer> AI_ATTEMPTS = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Long> AI_LAST_TRY = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Boolean> AI_DRAWER = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Long> AI_CLICK_AT = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Integer> AI_REAL_CLICKS = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Integer> AI_LIST_SIG = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Long> AI_DRAWER_AT = new WeakHashMap<>();
    private static final WeakHashMap<View, Float> AI_SAVED_ALPHA = new WeakHashMap<>();
    private static final WeakHashMap<View, Integer> AI_SAVED_SCRIM = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Boolean> WAS_STOPPED = new WeakHashMap<>();
    private static final WeakHashMap<Activity, View> AI_COVER = new WeakHashMap<>();
    private static final WeakHashMap<Activity, java.util.List<WeakReference<View>>> AI_HIDDEN_CONTENT = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Long> AI_COVER_AT = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Boolean> AI_FINISHING = new WeakHashMap<>();
    /** Scroll-geometry ring log, only filled when the diagnostic dump patch is on. */
    private static final StringBuilder SCROLL_LOG = new StringBuilder();
    private static String lastScrollLine = "";

    private GlassBar() {
    }

    /** Marker rewritten to true by the diagnostic dump patch; off by default. */
    public static boolean dumpPatched() {
        return false;
    }

    public static synchronized void install(Application app) {
        if (installed || app == null) return;
        installed = true;
        try {
            app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
                @Override public void onActivityCreated(Activity a, Bundle b) { onCreated(a); }
                @Override public void onActivityStarted(Activity a) { onStarted(a); }
                @Override public void onActivityResumed(Activity a) { schedule(a); }
                @Override public void onActivityPaused(Activity a) { FRAME_LOOP.put(a, Boolean.FALSE); }
                @Override public void onActivityStopped(Activity a) { onStopped(a); }
                @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
                @Override public void onActivityDestroyed(Activity a) { LISTENING.remove(a); }
            });
        } catch (Throwable ignored) {
        }
    }


    private static boolean isLauncherOpen(Activity a) {
        try {
            android.content.Intent i = a.getIntent();
            if (i == null || i.getAction() == null || !i.getAction().contains("MAIN")) return false;
            return (i.getFlags() & android.content.Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0;
        } catch (Throwable ignored) { return false; }
    }
    private static void resetAllInboxes(Activity a) {
        AI_DONE.remove(a); AI_ATTEMPTS.remove(a); AI_LAST_TRY.remove(a); AI_DRAWER.remove(a); AI_CLICK_AT.remove(a); AI_REAL_CLICKS.remove(a); AI_LIST_SIG.remove(a); AI_DRAWER_AT.remove(a); AI_FINISHING.remove(a);
    }
    // Cold launcher load only. Returning from recents or switching
    // back into Gmail must never reopen the drawer or re-run restore
    // (device verdict 2026-12-21: drawer opened/closed on every
    // app switch back). So state resets only in onCreated, never in
    // onStarted, and stopping cancels any pending restore for good.
    private static void onCreated(Activity a) {
        // Rollback 1.0.24 (device verdict dump gmail_7 attempts=32
        // realClicks=3): auto All inboxes made Gmail open in ~4s and
        // still needed a manual tap. Back to the fast state Бос
        // approved: app opens immediately, no cover, no delay, no
        // drawer clicks; he selects All inboxes himself.
        AI_DONE.put(a, Boolean.TRUE);
    }
    private static void onStarted(Activity a) { WAS_STOPPED.remove(a); if (!allInboxesPending(a)) removeCover(a); }
    private static void onStopped(Activity a) {
        WAS_STOPPED.put(a, Boolean.TRUE);
        AI_DONE.put(a, Boolean.TRUE);
        removeCover(a);
        restoreDrawerVisibility();
    }
    /** Blank cover over the whole activity while All inboxes loads.
     *  The drawer navigation happens underneath; Бос sees a plain
     *  splash-coloured screen for about a second, never the drawer. */
    private static void showCover(Activity a) {
        try {
            if (!allInboxesPending(a)) return;
            View decor = a.getWindow().getDecorView();
            if (!(decor instanceof ViewGroup)) return;
            // 1.0.20 device verdict: drawer still visibly opened under
            // the cover (dump gmail_0: attempts=10, realClicks=2). The
            // cover is added in onCreated, before Gmail sets its
            // content, and the Material drawer carries elevation, so
            // it can draw above a plain sibling cover. Belt and
            // braces: hide the whole content view (alpha 0; clicks,
            // layout and on-screen checks are unaffected) and give
            // the cover maximum elevation/translationZ.
            View content = decor.findViewById(android.R.id.content);
            if (content != null && content.getAlpha() != 0f) {
                java.util.List<WeakReference<View>> hidden = AI_HIDDEN_CONTENT.get(a);
                if (hidden == null) { hidden = new ArrayList<>(); AI_HIDDEN_CONTENT.put(a, hidden); }
                boolean known = false;
                for (WeakReference<View> r : hidden) if (r.get() == content) known = true;
                if (!known) hidden.add(new WeakReference<>(content));
                content.setAlpha(0f);
            }
            View existing = AI_COVER.get(a);
            if (existing != null && existing.getParent() == decor) {
                existing.setElevation(dp(a, 1000));
                existing.setTranslationZ(dp(a, 1000));
                existing.bringToFront(); return;
            }
            FrameLayout cover = new FrameLayout(a);
            int bg = themeBackground(a);
            if (bg == 0) bg = isNight(a) ? Color.rgb(16,16,20) : Color.rgb(250,250,252);
            cover.setBackgroundColor(bg);
            cover.setClickable(true);
            cover.setFocusable(true);
            cover.setElevation(dp(a, 1000));
            cover.setTranslationZ(dp(a, 1000));
            ((ViewGroup) decor).addView(cover, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            cover.bringToFront();
            AI_COVER.put(a, cover);
            AI_COVER_AT.put(a, System.currentTimeMillis());
            // Hard cap: never leave a blank cover stuck over Gmail.
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                if (AI_COVER.get(a) == cover) {
                    AI_DONE.put(a, Boolean.TRUE);
                    restoreDrawerVisibility();
                    removeCover(a);
                }
            }, 4000);
        } catch (Throwable ignored) {}
    }
    /** Restore content alpha unconditionally: every view we hid,
     *  plus whatever android.R.id.content is right now. 1.0.21
     *  device verdict (dump gmail_3: cover=false, attempts=18):
     *  cover was removed but the screen stayed black, so a single
     *  tracked view was not enough. */
    private static void restoreContentAlpha(Activity a) {
        try {
            java.util.List<WeakReference<View>> hidden = AI_HIDDEN_CONTENT.remove(a);
            if (hidden != null) for (WeakReference<View> r : hidden) {
                View v = r.get(); if (v != null) v.setAlpha(1f);
            }
            View decor = a.getWindow().getDecorView();
            View content = decor.findViewById(android.R.id.content);
            if (content != null && content.getAlpha() == 0f) content.setAlpha(1f);
        } catch (Throwable ignored) {}
    }
    private static void removeCover(Activity a) {
        try {
            restoreContentAlpha(a);
            AI_COVER_AT.remove(a);
            View cover = AI_COVER.remove(a);
            if (cover != null && cover.getParent() instanceof ViewGroup) {
                ((ViewGroup) cover.getParent()).removeView(cover);
            }
        } catch (Throwable ignored) {}
    }
    private static boolean allInboxesPending(Activity a) {
        return false; // auto restore removed in 1.0.24, see onCreated
    }

    /** Ask the display for its highest refresh rate (120Hz on
     *  Find X9 Pro) so the conversation list can scroll at 120fps.
     *  Gmail does not request it itself and ColorOS may otherwise
     *  cap the window at 60Hz. Local window attribute only. */
    private static void request120Hz(Activity activity) {
        try {
            android.view.Window w = activity.getWindow();
            android.view.WindowManager.LayoutParams lp = w.getAttributes();
            if (lp.preferredRefreshRate < 120f) {
                lp.preferredRefreshRate = 120f;
                w.setAttributes(lp);
            }
        } catch (Throwable ignored) {}
    }

    private static void schedule(Activity activity) {
        request120Hz(activity);
        Handler handler = new Handler(Looper.getMainLooper());
        for (long delay : new long[]{0, 100, 250, 500, 900, 1400, 2200, 3500}) {
            handler.postDelayed(() -> apply(activity), delay);
        }
        try {
            if (!Boolean.TRUE.equals(LISTENING.get(activity))) {
                LISTENING.put(activity, Boolean.TRUE);
                View decor = activity.getWindow().getDecorView();
                decor.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
                    // 120fps fast path (1.0.25): global layout fires
                    // on every scroll frame while the list lays out
                    // rows. If the capsule is already styled and
                    // intact and no dump is due, do literally
                    // nothing: no watchdog findViewById traversal,
                    // no centred check, no hierarchy scan. A
                    // recreated/reset bar fails capsuleIntact and
                    // falls through to the full apply immediately.
                    View bar = STYLED_BAR.get(activity);
                    if (!dumpPatched() && bar != null
                            && capsuleIntact(activity, bar, isNight(activity))
                            && bar.getPaddingTop() == bar.getPaddingBottom()) return;
                    apply(activity);
                });
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean capsuleIntact(Activity activity, View bar, boolean night) {
        // Visibility is NOT checked: Gmail hides/translates the bar
        // while scrolling, and treating that as broken ran a full
        // hierarchy scan on every layout pass, throttling 120fps
        // scrolling. A hidden but styled bar needs no work at all.
        if (bar == null || bar.getParent() == null || !bar.isAttachedToWindow()) return false;
        if (bar.getBackground() != OUR_BG.get(bar)) return false;
        if (!Boolean.valueOf(night).equals(STYLED_NIGHT.get(bar))) return false;
        ViewGroup.LayoutParams lp = bar.getLayoutParams();
        if (lp == null || lp.height != dp(activity, 62)) return false;
        if (lp instanceof MarginLayoutParams) {
            MarginLayoutParams mlp = (MarginLayoutParams) lp;
            if (mlp.leftMargin != dp(activity, 72) || mlp.rightMargin != dp(activity, 72)
                    || mlp.bottomMargin != dp(activity, 12)) return false;
        }
        if (lp instanceof FrameLayout.LayoutParams
                && ((FrameLayout.LayoutParams) lp).gravity
                        != (Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL)) return false;
        if (lp instanceof LinearLayout.LayoutParams
                && ((LinearLayout.LayoutParams) lp).gravity != Gravity.CENTER_HORIZONTAL) return false;
        return true;
    }

    private static synchronized void apply(Activity activity) {
        // Watchdog: never leave Gmail black. If restore is done or
        // the cover outlived its cap, force alpha back and drop it.
        try {
            Long coverAt = AI_COVER_AT.get(activity);
            if (!allInboxesPending(activity)) {
                // Only touch alpha if we actually hid something;
                // restoreContentAlpha traverses for android.R.id.content
                // and must not run on scroll layout passes (1.0.25).
                if (AI_COVER.containsKey(activity) || AI_HIDDEN_CONTENT.containsKey(activity)) removeCover(activity);
            } else if (coverAt != null && System.currentTimeMillis() - coverAt > 4000) {
                AI_DONE.put(activity, Boolean.TRUE);
                restoreDrawerVisibility();
                removeCover(activity);
            }
        } catch (Throwable ignored) {}
        if (applying) return;
        long now = System.currentTimeMillis();
        boolean night = isNight(activity);
        boolean nightChanged = LAST_NIGHT.get(activity) != null
                && LAST_NIGHT.get(activity) != night;
        LAST_NIGHT.put(activity, night);
        View styledBar = STYLED_BAR.get(activity);
        boolean intact = !nightChanged && capsuleIntact(activity, styledBar, night);
        if (intact && !centeredOk(styledBar)) {
            // Tab instance reset its item gravity/label space (Mail tab
            // icons at the top). Fix directly on the known bar: cheap,
            // no hierarchy scan, no capsule restyle.
            ensureCentered(styledBar);
        }
        if (intact) {
            // Bar is fine. Still service All inboxes (Gmail) and an
            // honest periodic dump refresh; neither may be skipped
            // just because the capsule is already styled.
            boolean dumpDue = dumpPatched() && (LAST_DUMP_AT.get(activity) == null
                    || now - LAST_DUMP_AT.get(activity) >= 15000);
            if (!allInboxesPending(activity) && !dumpDue) return;
            Long last = LAST_APPLY.get(activity);
            if (!dumpDue && last != null && now - last < (allInboxesPending(activity) ? 100 : 300)) return;
        } else if (styledBar == null && !nightChanged) {
            // No bar styled yet: throttle full hierarchy scans only.
            // A styled-but-broken bar (Gmail recreates hub_tabs_nav per
            // tab, Maps resets bottom_nav params) re-styles immediately
            // on this layout pass, never inside a throttle window.
            Long last = LAST_APPLY.get(activity);
            if (last != null && now - last < (allInboxesPending(activity) ? 100 : 400)) return;
        }
        LAST_APPLY.put(activity, now);
        applying = true;
        try {
            doApply(activity);
        } catch (Throwable ignored) {
        } finally {
            applying = false;
        }
    }

    private static void doApply(Activity activity) {
        View decor = activity.getWindow().getDecorView();
        int rootH = decor.getHeight();
        int rootW = decor.getWidth();
        if (rootH == 0 || rootW == 0) return;

        List<View> all = new ArrayList<>();
        collect(decor, all, 0);
        // restoreAllInboxes removed in 1.0.24: manual All inboxes, fast open

        StringBuilder dump = new StringBuilder();
        dump.append("glass-bar-dump v1 activity=").append(activity.getClass().getName())
                .append(" root=").append(rootW).append('x').append(rootH)
                .append(" night=").append(isNight(activity)).append('\n');

        View best = null;
        int bestScore = -1;
        int bestLabels = 0;
        boolean bestClassMatch = false;
        List<View> composeViews = new ArrayList<>();

        for (View v : all) {
            if (OVERLAY_TAG.equals(v.getTag())) continue;
            String cls = v.getClass().getName();
            if (cls.contains("AndroidComposeView")) {
                composeViews.add(v);
            }
            if (!(v instanceof ViewGroup) || v.getVisibility() != View.VISIBLE) continue;
            int[] loc = new int[2];
            v.getLocationOnScreen(loc);
            int top = loc[1];
            int h = v.getHeight();
            int w = v.getWidth();
            if (top < rootH / 2 || h < dp(activity, 36) || h > dp(activity, 170)
                    || w < rootW * 0.55f) continue;
            if (top + h < rootH - dp(activity, 180)) continue;

            Set<String> labels = labelMatches(v);
            String lower = (cls + " " + idName(v)).toLowerCase(Locale.ROOT);
            boolean classMatch = cls.contains("BottomNavigationView")
                    || cls.contains("NavigationBarView");
            int score = labels.size() * 50;
            if (classMatch) score += 120;
            if (lower.contains("bottom")) score += 40;
            if (lower.contains("navigation")) score += 40;
            if (lower.contains("tab")) score += 20;
            if (((ViewGroup) v).getChildCount() >= 2) score += 10;
            if (score <= 0) continue;
            dump.append("candidate score=").append(score)
                    .append(" labels=").append(labels)
                    .append(" class=").append(cls)
                    .append(" id=").append(idName(v))
                    .append(" bounds=[").append(loc[0]).append(',').append(top)
                    .append(',').append(loc[0] + w).append(',').append(top + h).append(']')
                    .append(" children=").append(((ViewGroup) v).getChildCount())
                    .append('\n');
            // Gmail: style ONLY the real BottomNavigationView
            // (hub_tabs_nav), never its container. Styling
            // hub_tabs_nav_container stacked capsule outlines on
            // nested containers (device dump 2026-12-21, 1.0.13).
            if (!classMatch) continue;
            if (score > bestScore) {
                bestScore = score;
                best = v;
                bestLabels = labels.size();
                bestClassMatch = classMatch;
            }
        }
        java.util.List<WeakReference<View>> refs = new ArrayList<>();
        for (View cv : composeViews) refs.add(new WeakReference<>(cv));
        COMPOSE_VIEWS.put(activity, refs);
        dump.append("composeViews=").append(composeViews.size())
                .append(" bestScore=").append(bestScore).append('\n');

        boolean applied = false;
        int capsuleTop = -1;
        if (best != null && bestScore >= 100 && (bestLabels >= 2 || bestClassMatch)) {
            boolean wasStyled = Boolean.TRUE.equals(STYLED.get(best));
            styleBar(activity, best);
            STYLED.put(best, Boolean.TRUE);
            removeOverlay(decor);
            int[] loc = new int[2];
            best.getLocationOnScreen(loc);
            capsuleTop = loc[1];
            dump.append("applied=direct-view class=").append(best.getClass().getName())
                    .append(" id=").append(idName(best))
                    .append(" bounds=").append(boundsOf(best)).append('\n');
            applied = true;
            // Only lift FABs on a later pass, once the capsule margins have
            // laid out: an anchored FAB follows the bar by itself and must
            // not be lifted twice.
            if (wasStyled) liftFabs(activity, all, capsuleTop, dump);
        }

        if (!applied) {
            removeOverlay(decor);
            dump.append("applied=none reason=no bottom bar found (graceful no-op)\n");
            dump.append("== bottom region hierarchy ==\n");
            for (View v : all) {
                int[] loc = new int[2];
                v.getLocationOnScreen(loc);
                if (loc[1] > rootH * 0.55f && v.getHeight() > 0) {
                    dump.append(v.getClass().getName())
                            .append(" id=").append(idName(v))
                            .append(" desc=").append(String.valueOf(v.getContentDescription()))
                            .append(" bounds=[").append(loc[0]).append(',').append(loc[1])
                            .append(',').append(loc[0] + v.getWidth()).append(',')
                            .append(loc[1] + v.getHeight()).append("]\n");
                }
            }
        }

        if (dumpPatched()) {
            View sb = STYLED_BAR.get(activity);
            dump.append("styledBar=").append(sb == null ? "none" : sb.getClass().getName()
                    + " bounds=" + boundsOf(sb) + " paddingTop=" + sb.getPaddingTop()
                    + " paddingBottom=" + sb.getPaddingBottom()).append('\n');
            dump.append("allInboxesPending=").append(allInboxesPending(activity)).append(" attempts=").append(AI_ATTEMPTS.get(activity)).append(" drawerOpen=").append(drawerOpen(all)).append(" realClicks=").append(AI_REAL_CLICKS.get(activity)).append(" listSig=").append(listSignature(all)).append(" cover=").append(AI_COVER.containsKey(activity)).append('\n');
            dump.append("== scroll geometry log ==\n").append(SCROLL_LOG);
            String dumpText = dump.toString();
            if (!dumpText.equals(LAST_DUMP.get(activity))) {
                LAST_DUMP.put(activity, dumpText);
                LAST_DUMP_AT.put(activity, System.currentTimeMillis());
                writeDump(activity, dumpText);
            }
        }
    }


    /**
     * Gmail has no setting to default to All inboxes and forgets it on
     * relaunch. On every launcher open, select it via
     * the drawer (view or Compose semantics). Notification/deep-link
     * opens are left alone. No data leaves the device.
     */
    private static boolean inDrawer(View v) {
        View cur=v;
        for(int i=0;i<6 && cur!=null;i++){
            String id=idName(cur);
            if(id.contains("hub_drawer")||id.contains("label_view")||id.contains("drawer")) return true;
            cur=cur.getParent() instanceof View?(View)cur.getParent():null;
        }
        return false;
    }
    private static boolean drawerOpen(List<View> all){
        for(View v:all){ if(idName(v).contains("hub_drawer_label_container")){int[] l=new int[2];v.getLocationOnScreen(l); if(l[0]>=-40) return true;} }
        return false;
    }
    private static View drawerLayout(List<View> all){
        for(View v:all){
            View cur=v;
            for(int i=0;i<8 && cur!=null;i++){
                if(cur.getClass().getName().contains("DrawerLayout")) return cur;
                cur=cur.getParent() instanceof View?(View)cur.getParent():null;
            }
        }
        return null;
    }
    /**
     * 1.0.18 device verdict: the drawer visibly opened and clicked All
     * inboxes by itself (dump gmail_38: attempts=7, realClicks=2).
     * Gmail only honours a real visible-item click for this navigation
     * (off-screen clicks only mark selection), so the click stays, but
     * nothing of it may be seen: the drawer child is made fully
     * transparent and the scrim cleared before opening, opened through
     * DrawerLayout directly instead of the hamburger, and visibility
     * is restored after it closes. The user sees the list load
     * straight into All inboxes.
     */
    private static void hideDrawerForRestore(List<View> all){
        try{
            View dl=drawerLayout(all);
            if(dl instanceof ViewGroup){
                if(!AI_SAVED_SCRIM.containsKey(dl)){
                    int scrim=0x99000000;
                    try{
                        java.lang.reflect.Field f=dl.getClass().getDeclaredField("mScrimColor");
                        f.setAccessible(true); scrim=f.getInt(dl);
                    }catch(Throwable ignored){}
                    AI_SAVED_SCRIM.put(dl,scrim);
                }
                try{dl.getClass().getMethod("setScrimColor",int.class).invoke(dl,0);}catch(Throwable ignored){}
                ViewGroup g=(ViewGroup)dl;
                for(int i=0;i<g.getChildCount();i++){
                    View child=g.getChildAt(i);
                    boolean isDrawer=false;
                    List<View> sub=new ArrayList<>(); collect(child,sub,0);
                    for(View s:sub){ if(idName(s).contains("hub_drawer")){isDrawer=true;break;} }
                    if(!isDrawer){
                        try{
                            Object lp=child.getLayoutParams();
                            int grav=lp.getClass().getField("gravity").getInt(lp);
                            if((grav&Gravity.START)==Gravity.START||(grav&Gravity.LEFT)==Gravity.LEFT) isDrawer=true;
                        }catch(Throwable ignored){}
                    }
                    if(isDrawer){
                        if(!AI_SAVED_ALPHA.containsKey(child)) AI_SAVED_ALPHA.put(child,child.getAlpha());
                        child.setAlpha(0f);
                    }
                }
            }
        }catch(Throwable ignored){}
    }
    private static void restoreDrawerVisibility(){
        try{
            for(java.util.Map.Entry<View,Float> e:new ArrayList<>(AI_SAVED_ALPHA.entrySet())){
                if(e.getKey()!=null) e.getKey().setAlpha(e.getValue());
            }
            AI_SAVED_ALPHA.clear();
            for(java.util.Map.Entry<View,Integer> e:new ArrayList<>(AI_SAVED_SCRIM.entrySet())){
                if(e.getKey()!=null){
                    try{e.getKey().getClass().getMethod("setScrimColor",int.class).invoke(e.getKey(),e.getValue());}catch(Throwable ignored){}
                }
            }
            AI_SAVED_SCRIM.clear();
        }catch(Throwable ignored){}
    }
    private static void closeDrawer(Activity a,List<View> all){
        for(View v:all){
            View cur=v;
            for(int i=0;i<8 && cur!=null;i++){
                if(cur.getClass().getName().contains("DrawerLayout")){
                    try{cur.getClass().getMethod("closeDrawers").invoke(cur);return;}catch(Throwable ignored){}
                }
                cur=cur.getParent() instanceof View?(View)cur.getParent():null;
            }
        }
        for(View v:all){
            String d=v.getContentDescription()!=null?v.getContentDescription().toString().toLowerCase(Locale.ROOT):"";
            if(d.contains("close drawer")||d.contains("close navigation")){v.performClick();return;}
        }
    }
    private static View clickableAncestor(View v){
        View t=v; while(t!=null && !t.isClickable() && t.getParent() instanceof View) t=(View)t.getParent(); return t;
    }
    /** Hash of visible conversation rows only; no mail text is stored or logged. */
    private static int listSignature(List<View> all) {
        int h = 1, rows = 0;
        for (View v : all) {
            if (!v.getClass().getName().contains("ConversationItemView")) continue;
            if (!onScreen(v)) continue;
            rows++;
            List<View> kids = new ArrayList<>(); collect(v, kids, 0);
            for (View k : kids) {
                if (k instanceof TextView && ((TextView) k).getText() != null) {
                    h = 31 * h + ((TextView) k).getText().toString().hashCode();
                }
            }
            if (rows >= 6) break;
        }
        return rows == 0 ? 0 : h;
    }
    /** Drawer fully off-screen: every drawer label container ends at
     *  or left of x=0. drawerOpen() alone flips false mid-animation,
     *  and removing the cover then flashed the closing drawer
     *  (1.0.22 video). Cover stays until this is true plus a settle. */
    private static boolean drawerFullyClosed(List<View> all) {
        for (View v : all) {
            if (!idName(v).contains("hub_drawer_label_container")) continue;
            int[] l = new int[2]; v.getLocationOnScreen(l);
            if (l[0] + v.getWidth() > 0) return false;
        }
        return true;
    }
    private static void finishRestore(Activity activity) {
        if (Boolean.TRUE.equals(AI_FINISHING.get(activity))) return;
        AI_FINISHING.put(activity, Boolean.TRUE);
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            AI_FINISHING.remove(activity);
            try {
                List<View> a2 = new ArrayList<>();
                collect(activity.getWindow().getDecorView(), a2, 0);
                if (!drawerFullyClosed(a2)) { closeDrawer(activity, a2); return; }
                restoreDrawerVisibility(); removeCover(activity);
                AI_DONE.put(activity, Boolean.TRUE);
            } catch (Throwable ignored) {}
        }, 350);
    }
    private static void restoreAllInboxes(Activity activity, List<View> all) {
        if (Boolean.TRUE.equals(AI_DONE.get(activity))) return;
        try {
            if (!isLauncherOpen(activity)) { AI_DONE.put(activity, Boolean.TRUE); removeCover(activity); return; }
            showCover(activity);
            long now = System.currentTimeMillis();
            Long lastTry = AI_LAST_TRY.get(activity);
            if (lastTry != null && now - lastTry < 100) return;
            AI_LAST_TRY.put(activity, now);
            int attempts = AI_ATTEMPTS.get(activity) == null ? 0 : AI_ATTEMPTS.get(activity);
            attempts++; AI_ATTEMPTS.put(activity, attempts);
            int rootH = activity.getWindow().getDecorView().getHeight();
            boolean open = drawerOpen(all);
            int realClicks = AI_REAL_CLICKS.get(activity) == null ? 0 : AI_REAL_CLICKS.get(activity);
            Long clickAt = AI_CLICK_AT.get(activity);
            // Header outside the drawer. 1.0.17 device verdict: the
            // off-screen accessibility click marked All inboxes selected
            // in the menu but the conversation list stayed on the last
            // account and never refreshed (dump gmail_34: attempts=10,
            // pending=false, drawer closed). Selection state is not
            // navigation, so only a real visible drawer click counts,
            // and done requires that click plus a changed list, or a
            // second real click with the All inboxes header showing.
            boolean headerAll = false;
            for (View v : all) {
                if (v instanceof TextView && ((TextView) v).getText() != null
                        && isAllInboxes(((TextView) v).getText().toString())
                        && onScreen(v) && !inDrawer(v)) {
                    int[] loc = new int[2]; v.getLocationOnScreen(loc);
                    if ((rootH == 0 || loc[1] < rootH * 0.35f) && !open) headerAll = true;
                }
            }
            if (headerAll && realClicks >= 1 && clickAt != null && now - clickAt > 500) {
                Integer before = AI_LIST_SIG.get(activity);
                int sig = listSignature(all);
                boolean listChanged = sig != 0 && before != null && sig != before;
                // Real click + All inboxes header + drawer fully closed
                // is navigation done; waiting for the list signature
                // alone made Gmail feel slow and Бос clicked manually
                // (1.0.22 video, dump gmail_6 attempts=5). Cover is
                // removed only via finishRestore, after full close.
                if ((listChanged || drawerFullyClosed(all)) && drawerFullyClosed(all)) {
                    finishRestore(activity); return;
                }
                if (realClicks >= 2 && drawerFullyClosed(all)) { finishRestore(activity); return; }
                if (now - clickAt < 1500) return;
            } else if (clickAt != null && now - clickAt < 900) {
                if (open && now - clickAt > 150) closeDrawer(activity, all);
                return;
            }
            if (attempts > 120) {
                if (open) closeDrawer(activity, all);
                finishRestore(activity); return;
            }
            if (open && Boolean.TRUE.equals(AI_DRAWER.get(activity))) hideDrawerForRestore(all);
            // Real visible click only. No off-screen accessibility click.
            if (open) {
                for (int pass = 0; pass < 2; pass++) {
                    for (View v : all) {
                        String text = v instanceof TextView && ((TextView) v).getText() != null
                                ? ((TextView) v).getText().toString() : "";
                        String desc = v.getContentDescription() != null
                                ? v.getContentDescription().toString() : "";
                        boolean match = pass == 0 ? (isAllInboxes(text) || isAllInboxes(desc))
                                : (isAllMail(text) || isAllMail(desc));
                        if (!match || !onScreen(v)) continue;
                        View target = clickableAncestor(v);
                        if (target != null && target.performClick()) {
                            AI_LIST_SIG.put(activity, listSignature(all));
                            AI_REAL_CLICKS.put(activity, realClicks + 1);
                            AI_CLICK_AT.put(activity, now);
                            AI_DRAWER.remove(activity);
                            new Handler(Looper.getMainLooper()).postDelayed(
                                    () -> { try { List<View> a2=new ArrayList<>();
                                        collect(activity.getWindow().getDecorView(),a2,0);
                                        if (drawerOpen(a2)) closeDrawer(activity,a2);
                                        new Handler(Looper.getMainLooper()).postDelayed(
                                                () -> { List<View> a3=new ArrayList<>();
                                                    collect(activity.getWindow().getDecorView(),a3,0);
                                                    if (!drawerOpen(a3)) restoreDrawerVisibility();
                                                }, 350);
                                    } catch(Throwable ignored){} }, 200);
                            return;
                        }
                    }
                }
                return;
            }
            // Open the drawer invisibly (alpha 0, no scrim) through
            // DrawerLayout directly; no hamburger tap is seen. Throttled
            // so it is not toggled shut again during the animation.
            Long drawerAt = AI_DRAWER_AT.get(activity);
            if (drawerAt != null && now - drawerAt < 700) return;
            hideDrawerForRestore(all);
            View dl = drawerLayout(all);
            if (dl != null) {
                try {
                    dl.getClass().getMethod("openDrawer", int.class)
                            .invoke(dl, Gravity.START);
                    AI_DRAWER.put(activity, Boolean.TRUE);
                    AI_DRAWER_AT.put(activity, now);
                    return;
                } catch (Throwable ignored) {}
            }
            for (View v : all) {
                String desc = v.getContentDescription() != null
                        ? v.getContentDescription().toString().toLowerCase(Locale.ROOT) : "";
                if (desc.contains("navigation drawer") || desc.contains("open drawer")
                        || desc.equals("menu")) {
                    if (v.performClick()) {
                        AI_DRAWER.put(activity, Boolean.TRUE);
                        AI_DRAWER_AT.put(activity, now);
                    }
                    return;
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean onScreen(View v) {
        try {
            if (!v.isShown() || v.getWidth() == 0 || v.getHeight() == 0) return false;
            int[] loc = new int[2];
            v.getLocationOnScreen(loc);
            return loc[0] >= 0 && loc[1] >= 0;
        } catch (Throwable ignored) { return false; }
    }

    private static boolean isAllMail(String value) {
        String v = value.trim().toLowerCase(Locale.ROOT);
        return v.equals("all mail") || v.contains("вся пошта")
                || v.contains("вся почта") || v.contains("уся пошта");
    }

    private static boolean isAllInboxes(String value) {
        String v = value.trim().toLowerCase(Locale.ROOT);
        return v.equals("all inboxes") || v.contains("all inboxes")
                || v.contains("усі папки") || v.contains("все входящие")
                || v.contains("всі вхідні");
    }

    private static boolean clickSemantics(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 24) return false;
        CharSequence text = node.getText();
        CharSequence desc = node.getContentDescription();
        if ((text != null && isAllInboxes(text.toString()))
                || (desc != null && isAllInboxes(desc.toString()))) {
            AccessibilityNodeInfo target = node;
            for (int i = 0; i < 4 && target != null && !target.isClickable(); i++) {
                target = target.getParent();
            }
            if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true;
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                boolean done = clickSemantics(child, depth + 1);
                child.recycle();
                if (done) return true;
            }
        }
        return false;
    }

    private static void scanSemantics(Activity activity, AccessibilityNodeInfo node, int rootH, Rect union,
                                      Set<String> found, StringBuilder dump, int depth) {
        if (node == null || depth > 24) return;
        CharSequence text = node.getText();
        CharSequence desc = node.getContentDescription();
        String label = matchLabel(text != null ? text.toString() : null);
        if (label == null) label = matchLabel(desc != null ? desc.toString() : null);
        if (label != null) {
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            // Prefer the whole tab item (icon + label) over the label text
            // alone, so the capsule centres on the icon, not the caption.
            AccessibilityNodeInfo parent = node.getParent();
            if (parent != null) {
                Rect pb = new Rect();
                parent.getBoundsInScreen(pb);
                if (pb.height() >= dp(activity, 40) && pb.height() <= dp(activity, 110)
                        && pb.width() >= bounds.width() && pb.bottom > rootH / 2) {
                    bounds = pb;
                }
                parent.recycle();
            }
            if (bounds.top > rootH / 2 && bounds.height() > 0) {
                found.add(label);
                ITEMS.add(new Rect(bounds));
                if (node.isSelected() || node.isChecked()
                        || (parentSelected(node))) {
                    SELECTED.set(bounds);
                }
                if (union.isEmpty()) union.set(bounds);
                else union.union(bounds);
                dump.append("semantics label=").append(label)
                        .append(" bounds=").append(bounds.toShortString()).append('\n');
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                scanSemantics(activity, child, rootH, union, found, dump, depth + 1);
                child.recycle();
            }
        }
    }

    private static boolean parentSelected(AccessibilityNodeInfo node) {
        try {
            AccessibilityNodeInfo parent = node.getParent();
            if (parent == null) return false;
            boolean selected = parent.isSelected() || parent.isChecked();
            parent.recycle();
            return selected;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String matchLabel(String value) {
        if (value == null) return null;
        String v = value.trim().toLowerCase(Locale.ROOT);
        for (String label : LABELS) {
            if (v.equals(label) || v.startsWith(label + ",") || v.startsWith(label + " ")) {
                return label;
            }
        }
        return null;
    }

    private static Set<String> labelMatches(View root) {
        Set<String> found = new HashSet<>();
        List<View> views = new ArrayList<>();
        collect(root, views, 0);
        for (View v : views) {
            String label = null;
            if (v instanceof TextView) {
                CharSequence t = ((TextView) v).getText();
                if (t != null) label = matchLabel(t.toString());
            }
            if (label == null && v.getContentDescription() != null) {
                label = matchLabel(v.getContentDescription().toString());
            }
            if (label != null) found.add(label);
        }
        return found;
    }

    /** Capsule fill: light, dark, or near-black when the theme ground is black. */
    private static int capsuleColor(Activity activity) {
        if (!isNight(activity)) return Color.argb(235, 238, 241, 247);
        int ground = themeBackground(activity);
        boolean black = ground != 0
                && Color.red(ground) < 12 && Color.green(ground) < 12 && Color.blue(ground) < 12;
        return black ? Color.argb(238, 20, 20, 23) : Color.argb(232, 30, 30, 36);
    }

    private static int themeBackground(Context context) {
        try {
            TypedValue value = new TypedValue();
            if (context.getTheme().resolveAttribute(android.R.attr.colorBackground, value, true)) {
                if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT
                        && value.type <= TypedValue.TYPE_LAST_COLOR_INT) {
                    return value.data;
                }
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }


    /**
     * Icons centred vertically on BOTH tabs. Meet centred itself, Mail
     * kept icons at the top: its item layout reserves label space below
     * the icon (label not shown) and gravity is top. Cheap direct-child
     * check only, so apply() can verify it on every layout pass without
     * scanning the hierarchy; mutation happens once per tab instance.
     */
    private static boolean centeredOk(View bar) {
        // Gmail reapplies its bottom window-inset padding to the bar
        // after styling (device dump 1.0.15: paddingTop=0,
        // paddingBottom=48), which pushes the menu and icons up in
        // the capsule. Unequal vertical padding = not centred.
        if (bar.getPaddingTop() != bar.getPaddingBottom()) return false;
        if (!(bar instanceof ViewGroup) || ((ViewGroup) bar).getChildCount() == 0) return true;
        View menu = ((ViewGroup) bar).getChildAt(0);
        if (menu instanceof LinearLayout
                && (((LinearLayout) menu).getGravity() & Gravity.VERTICAL_GRAVITY_MASK)
                        != Gravity.CENTER_VERTICAL) return false;
        if (!(menu instanceof ViewGroup)) return true;
        ViewGroup items = (ViewGroup) menu;
        for (int i = 0; i < items.getChildCount(); i++) {
            View item = items.getChildAt(i);
            if (item instanceof LinearLayout
                    && (((LinearLayout) item).getGravity() & Gravity.VERTICAL_GRAVITY_MASK)
                            != Gravity.CENTER_VERTICAL) return false;
            if (item instanceof ViewGroup) {
                ViewGroup inner = (ViewGroup) item;
                for (int j = 0; j < inner.getChildCount(); j++) {
                    View child = inner.getChildAt(j);
                    if (child instanceof TextView && child.getVisibility() == View.VISIBLE
                            && ((TextView) child).getText() != null
                            && matchLabel(((TextView) child).getText().toString()) != null) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static void ensureCentered(View bar) {
        // Equalise the bar's own vertical padding so the menu sits in
        // the middle of the capsule, whatever inset padding Gmail
        // reapplied. Same total padding, split evenly.
        if (bar.getPaddingTop() != bar.getPaddingBottom()) {
            int each = (bar.getPaddingTop() + bar.getPaddingBottom()) / 2;
            bar.setPadding(bar.getPaddingLeft(), each, bar.getPaddingRight(), each);
        }
        if (!(bar instanceof ViewGroup) || ((ViewGroup) bar).getChildCount() == 0) return;
        View menu = ((ViewGroup) bar).getChildAt(0);
        if (menu instanceof LinearLayout) {
            ((LinearLayout) menu).setGravity(Gravity.CENTER_VERTICAL);
        }
        ViewGroup.LayoutParams mlp = menu.getLayoutParams();
        if (mlp != null && mlp.height != ViewGroup.LayoutParams.MATCH_PARENT) {
            mlp.height = ViewGroup.LayoutParams.MATCH_PARENT;
            menu.setLayoutParams(mlp);
        }
        if (!(menu instanceof ViewGroup)) return;
        ViewGroup items = (ViewGroup) menu;
        for (int i = 0; i < items.getChildCount(); i++) {
            View item = items.getChildAt(i);
            if (item instanceof LinearLayout) {
                ((LinearLayout) item).setGravity(Gravity.CENTER);
            }
            if (item.getPaddingTop() != 0 || item.getPaddingBottom() != 0) {
                item.setPadding(item.getPaddingLeft(), 0, item.getPaddingRight(), 0);
            }
            if (!(item instanceof ViewGroup)) continue;
            ViewGroup inner = (ViewGroup) item;
            for (int j = 0; j < inner.getChildCount(); j++) {
                View child = inner.getChildAt(j);
                // Label space reserved below the icon is what pushed
                // Mail-tab icons to the top; labels are not shown.
                if (child instanceof TextView && ((TextView) child).getText() != null
                        && matchLabel(((TextView) child).getText().toString()) != null) {
                    child.setVisibility(View.GONE);
                }
                ViewGroup.LayoutParams clp = child.getLayoutParams();
                if (clp instanceof MarginLayoutParams) {
                    MarginLayoutParams m = (MarginLayoutParams) clp;
                    if (m.topMargin != 0 || m.bottomMargin != 0) {
                        m.topMargin = 0;
                        m.bottomMargin = 0;
                        child.setLayoutParams(m);
                    }
                }
            }
        }
    }

    /** Floating pill on the real bar View: margins, rounded, translucent. */
    private static void styleBar(Activity activity, View bar) {
        boolean night = isNight(activity);
        // Direct-view restyle must be idempotent. Gmail/Maps own the
        // hide/show translation of hub_tabs_nav/bottom_nav and its
        // container; re-setting background, padding or layout params on
        // every global-layout pass during scroll forced relayouts and
        // made the real bar jump. Once our background, margins and
        // height are in place for this theme, touch nothing at all.
        ViewGroup.LayoutParams currentLp = bar.getLayoutParams();
        boolean marginsOk = !(currentLp instanceof MarginLayoutParams)
                || (((MarginLayoutParams) currentLp).leftMargin == dp(activity, 72)
                && ((MarginLayoutParams) currentLp).rightMargin == dp(activity, 72)
                && ((MarginLayoutParams) currentLp).bottomMargin == dp(activity, 12));
        ensureCentered(bar);
        if (Boolean.TRUE.equals(STYLED.get(bar))
                && Boolean.valueOf(night).equals(STYLED_NIGHT.get(bar))
                && bar.getBackground() == OUR_BG.get(bar)
                && marginsOk) {
            STYLED_BAR.put(activity, bar);
            return;
        }
        STYLED_NIGHT.put(bar, night);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                night ? new int[]{Color.argb(205, 58, 60, 72), Color.argb(195, 46, 48, 60)}
                      : new int[]{Color.argb(195, 238, 242, 248), Color.argb(185, 222, 230, 240)});
        bg.setShape(GradientDrawable.RECTANGLE);
        float r = Math.max(dp(activity, 28), bar.getHeight() / 2f);
        bg.setCornerRadii(new float[]{r, r, r, r, r, r, r, r});
        bg.setStroke(Math.max(1, dp(activity, 1)),
                night ? Color.argb(80, 255, 255, 255) : Color.argb(130, 80, 95, 120));
        bar.setBackground(bg);
        OUR_BG.put(bar, bg);
        STYLED_BAR.put(activity, bar);
        bar.setElevation(dp(activity, 8));
        bar.setClipToOutline(true);

        // Containers untouched: only the bar itself is styled.
        // Compact Telegram/YouTube height: tighter padding, smaller labels.
        // Extra top padding centres the icons vertically in the capsule:
        // device verdict 1.0.11 was icons sitting slightly high.
        bar.setPadding(bar.getPaddingLeft(), dp(activity, 5),
                bar.getPaddingRight(), dp(activity, 5));
        List<View> inner = new ArrayList<>();
        collect(bar, inner, 0);
        for (View child : inner) {
            if (child instanceof LinearLayout) {
                ((LinearLayout) child).setGravity(Gravity.CENTER_VERTICAL);
            }
            child.setPadding(child.getPaddingLeft(), Math.min(child.getPaddingTop(), dp(activity, 2)),
                    child.getPaddingRight(), Math.min(child.getPaddingBottom(), dp(activity, 2)));
            if (child instanceof TextView) {
                ((TextView) child).setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                ((TextView) child).setIncludeFontPadding(false);
            }
        }
        // Menu container fills the capsule height, centred vertically,
        // so icons centre on every tab instance, not just one.
        if (bar instanceof ViewGroup && ((ViewGroup) bar).getChildCount() > 0) {
            View menu = ((ViewGroup) bar).getChildAt(0);
            ViewGroup.LayoutParams mlp2 = menu.getLayoutParams();
            if (mlp2 != null && mlp2.height != ViewGroup.LayoutParams.MATCH_PARENT) {
                mlp2.height = ViewGroup.LayoutParams.MATCH_PARENT;
                menu.setLayoutParams(mlp2);
            }
            if (menu instanceof LinearLayout) {
                ((LinearLayout) menu).setGravity(Gravity.CENTER_VERTICAL);
            }
        }
        ViewGroup.LayoutParams lp = bar.getLayoutParams();
        boolean lpChanged = false;
        if (lp != null && lp.height != dp(activity, 62)) { lp.height = dp(activity, 62); lpChanged = true; }
        if (lp instanceof FrameLayout.LayoutParams
                && ((FrameLayout.LayoutParams) lp).gravity
                        != (Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL)) {
            ((FrameLayout.LayoutParams) lp).gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lpChanged = true;
        }
        if (lp instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams llp = (LinearLayout.LayoutParams) lp;
            if (llp.gravity != Gravity.CENTER_HORIZONTAL || llp.weight != 0f) {
                llp.gravity = Gravity.CENTER_HORIZONTAL;
                llp.weight = 0f;
                lpChanged = true;
            }
        }
        if (lp instanceof MarginLayoutParams) {
            MarginLayoutParams mlp = (MarginLayoutParams) lp;
            // Narrower Telegram-like capsule, centred.
            if (mlp.leftMargin != dp(activity, 72)
                    || mlp.rightMargin != dp(activity, 72)
                    || mlp.bottomMargin != dp(activity, 12)) {
                mlp.leftMargin = dp(activity, 72);
                mlp.rightMargin = dp(activity, 72);
                mlp.bottomMargin = dp(activity, 12);
                lpChanged = true;
            }
            if (lpChanged) bar.setLayoutParams(mlp);
        } else if (lp != null) {
            if (lpChanged) bar.setLayoutParams(lp);
            // No margins available: shrink width and centre so the bar
            // still floats instead of staying stock full-width (Maps light).
            int rootW = activity.getWindow().getDecorView().getWidth();
            if (rootW > 0) {
                lp.width = rootW - dp(activity, 144);
                bar.setLayoutParams(lp);
                bar.setTranslationX(dp(activity, 72));
            }
            bar.setTranslationY(-dp(activity, 10));
        }
    }

    /** Keep a floating action button clear above the capsule. */
    private static void liftFabs(Activity activity, List<View> all, int capsuleTop,
                                 StringBuilder dump) {
        for (View v : all) {
            if (v.getVisibility() != View.VISIBLE || Boolean.TRUE.equals(LIFTED.get(v))) continue;
            String cls = v.getClass().getName();
            String id = idName(v).toLowerCase(Locale.ROOT);
            boolean fab = cls.contains("FloatingActionButton")
                    || id.contains("fab") || id.contains("compose_button");
            if (!fab) continue;
            int[] loc = new int[2];
            v.getLocationOnScreen(loc);
            int bottom = loc[1] + v.getHeight();
            int clear = capsuleTop - dp(activity, 8);
            if (bottom > clear && loc[1] < capsuleTop + dp(activity, 80)) {
                int lift = Math.min(bottom - clear, dp(activity, 80));
                v.setTranslationY(v.getTranslationY() - lift);
                LIFTED.put(v, Boolean.TRUE);
                dump.append("fab lifted class=").append(cls)
                        .append(" id=").append(idName(v))
                        .append(" by=").append(lift).append('\n');
            }
        }
    }

    /** Pill geometry: centred on the icon centres, narrower than the bar. */
    private static int[] pillGeometry(Activity activity, Rect union, List<Rect> items,
                                      int rootW) {
        int pillH = Math.max(dp(activity, 54),
                Math.min(dp(activity, 68), union.height() + dp(activity, 8)));
        int pillTop = union.centerY() - pillH / 2;
        int first = Integer.MAX_VALUE;
        int last = Integer.MIN_VALUE;
        for (Rect item : items) {
            first = Math.min(first, item.centerX());
            last = Math.max(last, item.centerX());
        }
        int left;
        int right;
        if (first == Integer.MAX_VALUE || last <= first) {
            left = dp(activity, 14);
            right = rootW - dp(activity, 14);
        } else {
            // Telegram-like compact capsule: icon span plus a fixed
            // shoulder each side, centred on the icons, instead of the
            // near-full-width bar. Icons themselves are the app's own.
            int shoulder = dp(activity, 54);
            left = first - shoulder;
            right = last + shoulder;
            int minMargin = dp(activity, 14);
            if (left < minMargin) { right += minMargin - left; left = minMargin; }
            if (right > rootW - minMargin) {
                left -= right - (rootW - minMargin);
                right = rootW - minMargin;
            }
            left = Math.max(minMargin, left);
        }
        int stripTop = Math.max(0, Math.min(pillTop, union.top) - dp(activity, 6));
        return new int[]{left, right, pillTop, pillH, stripTop};
    }

    private static CapsuleOverlay findOverlay(View decor) {
        if (!(decor instanceof ViewGroup)) return null;
        ViewGroup root = (ViewGroup) decor;
        for (int i = 0; i < root.getChildCount(); i++) {
            View child = root.getChildAt(i);
            if (OVERLAY_TAG.equals(child.getTag()) && child instanceof CapsuleOverlay) {
                return (CapsuleOverlay) child;
            }
        }
        return null;
    }

    private static void installOverlay(Activity activity, View decor, Rect union,
                                       List<Rect> items, int rootW, int rootH) {
        if (!(decor instanceof ViewGroup)) return;
        ViewGroup root = (ViewGroup) decor;
        CapsuleOverlay overlay = findOverlay(decor);
        if (overlay == null) {
            overlay = new CapsuleOverlay(activity);
            overlay.setTag(OVERLAY_TAG);
            overlay.setClickable(false);
            overlay.setFocusable(false);
            overlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            // Full-screen overlay, geometry only in draw coordinates:
            // repositioning never changes layout params, so scroll
            // tracking cannot trigger a relayout shift.
            root.addView(overlay, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
        }
        int[] fixed = FIXED.get(activity);
        if (fixed != null && (fixed[6] != rootW || fixed[7] != rootH)) {
            FIXED.remove(activity);
            fixed = null;
        }
        if (fixed == null) {
            // First measure only from sane at-rest bounds; a translated
            // (mid-hide) sample must never become the anchor.
            if (!saneRest(activity, union, rootW, rootH)) {
                overlay.setAlpha(0f);
                logScroll("install rejected insane union=" + union.toShortString());
                return;
            }
            fixed = makeFixed(activity, union, items, rootW, rootH);
            FIXED.put(activity, fixed);
            logScroll("fixed anchored left=" + fixed[0] + " right=" + fixed[1]
                    + " top=" + fixed[2] + " height=" + fixed[3]
                    + " centerY=" + fixed[8]);
        }
        overlay.setVisibility(View.VISIBLE);
        overlay.setAlpha(Boolean.FALSE.equals(SHOWN.get(activity)) ? 0f : 1f);
        configureFixed(activity, overlay, fixed);
        overlay.bringToFront();
    }

    /**
     * Fixed-anchor scroll handling, v3. Root cause of the slip that
     * survived 1.0.6-1.0.9 (video 2026-12-21: after scroll up then down
     * the capsule sat dropped below the icons, wide, double light+dark
     * outline, icons at its top edge): the overlay geometry was copied
     * per frame from Compose semantics (accessibility) bounds, and those
     * bounds lag / go stale while Gmail translates the bar on scroll.
     * Following them can therefore draw the capsule where the bar was,
     * not where it is. No amount of faster following fixes stale input.
     *
     * New approach: the capsule is anchored FIXED at the bottom. Its
     * geometry is measured once from sane at-rest bounds (near the
     * bottom, expected height) and never moves during scroll. Live
     * semantics are used only as a visibility signal: bar at rest near
     * the anchor -> fade in; bar translated away / semantics lost ->
     * fade out fast at the same fixed place. A dropped, wide or double
     * capsule state is impossible by construction: geometry changes
     * only on a debounced settle re-measure where two sane samples
     * 300ms+ apart agree. Selected highlight updates only at rest.
     */
    private static boolean saneRest(Activity activity, Rect union, int rootW, int rootH) {
        return union != null && !union.isEmpty()
                && union.height() >= dp(activity, 36)
                && union.height() <= dp(activity, 100)
                && union.width() >= dp(activity, 80)
                && union.width() <= rootW
                && union.top >= rootH - dp(activity, 200)
                && union.bottom >= rootH - dp(activity, 130)
                && union.bottom <= rootH + dp(activity, 6);
    }

    private static int[] makeFixed(Activity activity, Rect union, List<Rect> items,
                                   int rootW, int rootH) {
        int[] g = pillGeometry(activity, union, items, rootW);
        int selCenter = SELECTED.isEmpty() ? -1 : SELECTED.centerX();
        return new int[]{g[0], g[1], g[2], g[3], g[4], selCenter, rootW, rootH,
                union.centerY()};
    }

    private static void configureFixed(Activity activity, CapsuleOverlay overlay,
                                       int[] fixed) {
        Rect selected = fixed[5] >= 0
                ? new Rect(fixed[5] - 1, fixed[2], fixed[5] + 1, fixed[2] + fixed[3])
                : new Rect();
        overlay.configure(isNight(activity), themeBackground(activity),
                fixed[0], fixed[1], fixed[2], fixed[3], fixed[4], selected);
    }

    private static void fadeTo(Activity activity, CapsuleOverlay overlay, boolean show) {
        if (Boolean.valueOf(show).equals(SHOWN.get(activity))) return;
        SHOWN.put(activity, show);
        logScroll("fade " + (show ? "in" : "out") + " (fixed anchor, no geometry follow)");
        overlay.setVisibility(View.VISIBLE);
        overlay.animate().cancel();
        overlay.animate().alpha(show ? 1f : 0f)
                .setDuration(show ? 140 : 80).start();
    }

    private static Rect scanUnion(Activity activity, int rootH, Set<String> found) {
        Rect union = new Rect();
        ITEMS.clear();
        SELECTED.setEmpty();
        java.util.List<WeakReference<View>> refs = COMPOSE_VIEWS.get(activity);
        if (refs == null) return union;
        for (WeakReference<View> ref : refs) {
            View compose = ref.get();
            if (compose == null) continue;
            AccessibilityNodeInfo rootNode = null;
            try {
                rootNode = compose.createAccessibilityNodeInfo();
                if (rootNode != null) {
                    scanSemantics(activity, rootNode, rootH, union, found,
                            new StringBuilder(), 0);
                }
            } catch (Throwable ignored) {
            } finally {
                if (rootNode != null) rootNode.recycle();
            }
        }
        return union;
    }

    private static void trackBar(Activity activity) {
        trackBar(activity, false);
    }

    private static void trackBar(Activity activity, boolean fromSettle) {
        try {
            View decor = activity.getWindow().getDecorView();
            CapsuleOverlay overlay = findOverlay(decor);
            if (overlay == null) {
                // Real-view bar path: the app resets the bar background
                // on tab/theme switches (Maps dark stock-bar flash).
                // Re-assert our capsule background pre-draw, same frame,
                // so the stock bar never reaches the screen.
                View bar = STYLED_BAR.get(activity);
                if (bar != null && bar.getBackground() != OUR_BG.get(bar)) {
                    styleBar(activity, bar);
                    logScroll("styled bar background re-asserted (app had reset it)");
                }
                return;
            }
            int rootH = decor.getHeight();
            int rootW = decor.getWidth();
            if (rootH == 0 || rootW == 0) return;
            int[] fixed = FIXED.get(activity);
            if (fixed != null && (fixed[6] != rootW || fixed[7] != rootH)) {
                FIXED.remove(activity);
                fixed = null;
            }
            Set<String> found = new HashSet<>();
            Rect union = scanUnion(activity, rootH, found);
            boolean sane = found.size() >= 2 && saneRest(activity, union, rootW, rootH);
            logScroll("track found=" + found + " union=" + union.toShortString()
                    + " sane=" + sane + " fixedTop=" + (fixed == null ? -1 : fixed[2])
                    + " shown=" + SHOWN.get(activity));
            if (fixed == null) {
                if (sane) {
                    installOverlay(activity, decor, union,
                            new ArrayList<>(ITEMS), rootW, rootH);
                }
                return;
            }
            boolean atRest = sane
                    && Math.abs(union.centerY() - fixed[8]) <= dp(activity, 10);
            if (atRest) {
                LAST_REST.put(activity, System.currentTimeMillis());
                configureFixed(activity, overlay, fixed);
                if (!SELECTED.isEmpty()
                        && Math.abs(SELECTED.centerY() - fixed[8]) <= dp(activity, 10)
                        && SELECTED.centerX() >= fixed[0]
                        && SELECTED.centerX() <= fixed[1]
                        && SELECTED.centerX() != fixed[5]) {
                    fixed[5] = SELECTED.centerX();
                    configureFixed(activity, overlay, fixed);
                }
                fadeTo(activity, overlay, true);
            } else if (found.size() < 2
                    && LAST_REST.get(activity) != null
                    && System.currentTimeMillis() - LAST_REST.get(activity) < 800) {
                // Semantics briefly lost on a tab switch: keep the
                // capsule up through the transient instead of blinking
                // out and back. A real hide still fades immediately
                // because the labels remain present but translated.
                logScroll("grace: semantics lost briefly, capsule kept");
            } else {
                // Bar translating/hidden or semantics stale: fade the
                // fixed capsule out instead of chasing stale bounds.
                LAST_MOVE_AT.put(activity, System.currentTimeMillis());
                fadeTo(activity, overlay, false);
                startFrameLoop(activity);
            }
            if (!fromSettle) scheduleSettle(activity);
        } catch (Throwable ignored) {
        }
    }

    /** Per-frame visibility check while the bar moves; geometry never follows. */
    private static void startFrameLoop(Activity activity) {
        if (Boolean.TRUE.equals(FRAME_LOOP.get(activity))) return;
        FRAME_LOOP.put(activity, Boolean.TRUE);
        Choreographer.getInstance().postFrameCallback(new Choreographer.FrameCallback() {
            @Override public void doFrame(long frameTimeNanos) {
                if (!Boolean.TRUE.equals(FRAME_LOOP.get(activity))) return;
                trackBar(activity);
                Long moved = LAST_MOVE_AT.get(activity);
                if (moved != null
                        && System.currentTimeMillis() - moved < 1200) {
                    Choreographer.getInstance().postFrameCallback(this);
                } else {
                    FRAME_LOOP.put(activity, Boolean.FALSE);
                    scheduleSettle(activity);
                }
            }
        });
    }

    /**
     * Debounced settle: only here may geometry change, and only when two
     * sane at-rest samples at least 300ms apart agree with each other.
     * Translated/stale bounds are rejected by saneRest().
     */
    private static void scheduleSettle(Activity activity) {
        long token = System.currentTimeMillis();
        SETTLE_TOKEN.put(activity, token);
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            Long current = SETTLE_TOKEN.get(activity);
            if (current == null || current != token) return;
            trackBar(activity, true);
            settleRemeasure(activity);
            if (dumpPatched()) {
                writeDump(activity, "glass-bar-dump scroll settle (fixed anchor)\n"
                        + "== scroll geometry log ==\n" + SCROLL_LOG);
            }
            View decor = activity.getWindow().getDecorView();
            CapsuleOverlay overlay = findOverlay(decor);
            if (overlay == null || overlay.getAlpha() < 0.05f) {
                LAST_APPLY.remove(activity);
                apply(activity);
            }
        }, 450);
    }

    private static void settleRemeasure(Activity activity) {
        try {
            View decor = activity.getWindow().getDecorView();
            CapsuleOverlay overlay = findOverlay(decor);
            if (overlay == null) return;
            int rootH = decor.getHeight();
            int rootW = decor.getWidth();
            if (rootH == 0 || rootW == 0) return;
            Set<String> found = new HashSet<>();
            Rect union = scanUnion(activity, rootH, found);
            if (found.size() < 2 || !saneRest(activity, union, rootW, rootH)) {
                logScroll("settle remeasure rejected union=" + union.toShortString());
                return;
            }
            int[] candidate = makeFixed(activity, union, new ArrayList<>(ITEMS),
                    rootW, rootH);
            int[] fixed = FIXED.get(activity);
            if (fixed == null) {
                FIXED.put(activity, candidate);
                configureFixed(activity, overlay, candidate);
                fadeTo(activity, overlay, true);
                logScroll("settle anchored fixed top=" + candidate[2]);
                return;
            }
            int tol = dp(activity, 3);
            if (Math.abs(candidate[2] - fixed[2]) <= tol
                    && Math.abs(candidate[0] - fixed[0]) <= tol
                    && Math.abs(candidate[1] - fixed[1]) <= tol) {
                PENDING.remove(activity);
                return;
            }
            int[] pending = PENDING.get(activity);
            Long pendingAt = PENDING_AT.get(activity);
            long now = System.currentTimeMillis();
            if (pending != null && pendingAt != null && now - pendingAt >= 300
                    && Math.abs(candidate[2] - pending[2]) <= tol
                    && Math.abs(candidate[0] - pending[0]) <= tol
                    && Math.abs(candidate[1] - pending[1]) <= tol) {
                FIXED.put(activity, candidate);
                PENDING.remove(activity);
                configureFixed(activity, overlay, candidate);
                fadeTo(activity, overlay, true);
                logScroll("settle re-anchored fixed top=" + candidate[2]
                        + " left=" + candidate[0] + " right=" + candidate[1]);
            } else {
                PENDING.put(activity, candidate);
                PENDING_AT.put(activity, now);
                logScroll("settle candidate pending top=" + candidate[2]
                        + " (needs agreeing sample)");
                new Handler(Looper.getMainLooper()).postDelayed(
                        () -> settleRemeasure(activity), 400);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void removeOverlay(View decor) {
        if (!(decor instanceof ViewGroup)) return;
        ViewGroup root = (ViewGroup) decor;
        for (int i = root.getChildCount() - 1; i >= 0; i--) {
            if (OVERLAY_TAG.equals(root.getChildAt(i).getTag())) {
                root.removeViewAt(i);
            }
        }
    }

    /**
     * Non-clickable capsule drawn over a Compose bottom bar. Erases the
     * flat strip outside the pill with the app background colour, then
     * tints the pill translucent so icons/labels underneath stay sharp
     * and readable. Touches fall through to the real bar.
     */
    public static final class CapsuleOverlay extends View {
        private final Paint erasePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean night;
        private int ground;
        private int pillLeft;
        private int pillRight;
        private int pillTopOffset;
        private int pillHeight;
        private int stripTop;
        private int selLeft;
        private int selRight;
        private int selTop;
        private int selBottom;

        public CapsuleOverlay(Context context) {
            super(context);
            setLayerType(View.LAYER_TYPE_SOFTWARE, null);
            strokePaint.setStyle(Paint.Style.STROKE);
        }

        void configure(boolean night, int ground, int pillLeft, int pillRight,
                       int pillTopOffset, int pillHeight, int stripTop,
                       Rect selected) {
            int sL = 0, sR = 0, sT = 0, sB = 0;
            if (selected != null && !selected.isEmpty()) {
                // Highlight covers icon AND label: a centred pill around
                // the selected item, nearly the capsule's full height.
                int halfW = dp(getContext(), 40);
                sL = selected.centerX() - halfW;
                sR = selected.centerX() + halfW;
                sT = pillTopOffset + dp(getContext(), 5);
                sB = pillTopOffset + pillHeight - dp(getContext(), 5);
            }
            if (this.night == night && this.ground == ground
                    && this.pillLeft == pillLeft && this.pillRight == pillRight
                    && this.pillTopOffset == pillTopOffset
                    && this.pillHeight == pillHeight && this.stripTop == stripTop
                    && this.selLeft == sL && this.selRight == sR
                    && this.selTop == sT && this.selBottom == sB) {
                return;
            }
            this.night = night;
            this.ground = ground;
            this.pillLeft = pillLeft;
            this.pillRight = pillRight;
            this.pillTopOffset = pillTopOffset;
            this.pillHeight = pillHeight;
            this.stripTop = stripTop;
            this.selLeft = sL;
            this.selRight = sR;
            this.selTop = sT;
            this.selBottom = sB;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            RectF pill = new RectF(pillLeft, pillTopOffset, pillRight,
                    pillTopOffset + pillHeight);
            float radius = pill.height() / 2f;

            boolean blackGround = ground != 0 && Color.red(ground) < 12
                    && Color.green(ground) < 12 && Color.blue(ground) < 12;
            int erase = blackGround ? Color.rgb(0, 0, 0)
                    : (night ? Color.rgb(19, 19, 20) : Color.rgb(248, 250, 253));
            erasePaint.setColor(erase);
            Path outside = new Path();
            outside.addRect(0, stripTop, w, h, Path.Direction.CW);
            Path pillPath = new Path();
            pillPath.addRoundRect(pill, radius, radius, Path.Direction.CW);
            outside.op(pillPath, Path.Op.DIFFERENCE);
            canvas.drawPath(outside, erasePaint);

            // Matte Telegram-style frost: near-opaque flat milky gradient so
            // content behind is washed out, not readable through the bar.
            fillPaint.setShader(new LinearGradient(0, pill.top, 0, pill.bottom,
                    night ? Color.argb(205, 58, 60, 72) : Color.argb(195, 238, 242, 248),
                    night ? Color.argb(195, 46, 48, 60) : Color.argb(185, 222, 230, 240),
                    Shader.TileMode.CLAMP));
            Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
            shadow.setColor(Color.argb(night ? 90 : 70, 30, 40, 60));
            RectF shadowRect = new RectF(pill.left, pill.top + dp(getContext(), 3),
                    pill.right, pill.bottom + dp(getContext(), 3));
            canvas.drawRoundRect(shadowRect, radius, radius, shadow);
            canvas.drawRoundRect(pill, radius, radius, fillPaint);
            // Matte frost: only a whisper of top light, no glossy shine.
            Paint hi = new Paint(Paint.ANTI_ALIAS_FLAG);
            hi.setShader(new LinearGradient(0, pill.top, 0, pill.top + pill.height() / 2f,
                    night ? Color.argb(22, 255, 255, 255) : Color.argb(32, 255, 255, 255),
                    Color.argb(0, 255, 255, 255), Shader.TileMode.CLAMP));
            canvas.save();
            Path clip = new Path();
            clip.addRoundRect(pill, radius, radius, Path.Direction.CW);
            canvas.clipPath(clip);
            canvas.drawRect(pill.left, pill.top, pill.right,
                    pill.top + pill.height() / 2f, hi);
            canvas.restore();

            if (selRight > selLeft) {
                Paint sel = new Paint(Paint.ANTI_ALIAS_FLAG);
                sel.setColor(night ? Color.argb(115, 138, 180, 248)
                        : Color.argb(95, 26, 115, 232));
                RectF selRect = new RectF(selLeft, selTop, selRight, selBottom);
                float selRadius = selRect.height() / 2f;
                canvas.drawRoundRect(selRect, selRadius, selRadius, sel);
                Paint selStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
                selStroke.setStyle(Paint.Style.STROKE);
                selStroke.setStrokeWidth(Math.max(1f, dp(getContext(), 1)));
                selStroke.setColor(night ? Color.argb(170, 168, 199, 250)
                        : Color.argb(150, 26, 115, 232));
                canvas.drawRoundRect(selRect, selRadius, selRadius, selStroke);
            }

            strokePaint.setStrokeWidth(Math.max(1f, dp(getContext(), 1)));
            strokePaint.setColor(night ? Color.argb(80, 255, 255, 255)
                    : Color.argb(130, 80, 95, 120));
            canvas.drawRoundRect(pill, radius, radius, strokePaint);
        }
    }

    private static String boundsOf(View v) {
        int[] loc = new int[2];
        v.getLocationOnScreen(loc);
        return "[" + loc[0] + "," + loc[1] + "," + (loc[0] + v.getWidth())
                + "," + (loc[1] + v.getHeight()) + "]";
    }

    private static void collect(View v, List<View> out, int depth) {
        if (depth > 16 || out.size() > 6000) return;
        out.add(v);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), out, depth + 1);
        }
    }

    private static String idName(View v) {
        try {
            if (v.getId() == View.NO_ID) return "none";
            return v.getResources().getResourceEntryName(v.getId());
        } catch (Throwable ignored) {
            return String.valueOf(v.getId());
        }
    }

    private static boolean isNight(Context context) {
        int mode = context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static void logScroll(String line) {
        if (!dumpPatched() || line.equals(lastScrollLine)) return;
        lastScrollLine = line;
        SCROLL_LOG.append(System.currentTimeMillis()).append(' ').append(line).append('\n');
        if (SCROLL_LOG.length() > 60000) SCROLL_LOG.delete(0, SCROLL_LOG.length() - 60000);
    }

    private static void writeDump(Context context, String text) {
        // Primary: Downloads via MediaStore (no permission needed on
        // Android 10+), so the file is visible in the Files/Downloads
        // app. Local only; nothing leaves the device.
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                Uri collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
                try (Cursor cursor = context.getContentResolver().query(collection,
                        new String[]{MediaStore.Downloads._ID},
                        MediaStore.Downloads.DISPLAY_NAME + "=? AND "
                                + MediaStore.Downloads.RELATIVE_PATH + "=?",
                        new String[]{DUMP_FILE, Environment.DIRECTORY_DOWNLOADS + "/"},
                        null)) {
                    if (cursor != null) {
                        while (cursor.moveToNext()) {
                            context.getContentResolver().delete(
                                    Uri.withAppendedPath(collection,
                                            String.valueOf(cursor.getLong(0))),
                                    null, null);
                        }
                    }
                }
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, DUMP_FILE);
                values.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
                values.put(MediaStore.Downloads.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS);
                Uri uri = context.getContentResolver().insert(collection, values);
                if (uri != null) {
                    try (OutputStream out = context.getContentResolver()
                            .openOutputStream(uri, "wt")) {
                        if (out != null) {
                            out.write(text.getBytes(StandardCharsets.UTF_8));
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        // Fallback copy in app external files.
        try {
            File dir = context.getExternalFilesDir(null);
            if (dir == null) dir = context.getFilesDir();
            File file = new File(dir, DUMP_FILE);
            try (FileWriter writer = new FileWriter(file, false)) {
                writer.write(text);
            }
        } catch (Throwable ignored) {
        }
    }
}
