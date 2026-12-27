package org.ungoogled.ui;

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
 * BOS floating Liquid Glass bottom bar (Maps variant; the Gmail variant is
 * the same code with its own tab labels in org.ungoogled.gmail.GlassBar).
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
 * If no bar exists on a screen this is a graceful no-op.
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
    private static final String[] LABELS = {"explore", "saved", "contribute", "add", "you", "trips", "updates", "notifications", "go", "nearby", "commute", "огляд", "збережено", "додати", "обзор", "сохранено", "добавить", "ви", "вы"};
    private static final String DUMP_FILE = "maps-glass-dump.txt";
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
    private static final StringBuilder SCROLL_LOG = new StringBuilder();
    private static String lastScrollLine = "";
    private static final WeakHashMap<Activity, Long> LAST_REST = new WeakHashMap<>();
    private static final WeakHashMap<Activity, View> STYLED_BAR = new WeakHashMap<>();
    private static final WeakHashMap<Activity, String> LAST_DUMP = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Long> LAST_DUMP_AT = new WeakHashMap<>();
    private static final WeakHashMap<View, android.graphics.drawable.Drawable> OUR_BG =
            new WeakHashMap<>();
    private static final WeakHashMap<View, Boolean> CHIP_LISTENING =
            new WeakHashMap<>();
    private static boolean installed;
    private static boolean applying;
    private static final List<Rect> ITEMS = new ArrayList<>();
    private static final Rect SELECTED = new Rect();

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


    private static void onCreated(Activity a) { }
    private static void onStarted(Activity a) { }
    private static void onStopped(Activity a) { }
    private static boolean allInboxesPending(Activity a) { return false; }

    private static void schedule(Activity activity) {
        Handler handler = new Handler(Looper.getMainLooper());
        for (long delay : new long[]{0, 300, 800, 1600, 3000, 5000}) {
            handler.postDelayed(() -> apply(activity), delay);
        }
        try {
            if (!Boolean.TRUE.equals(LISTENING.get(activity))) {
                LISTENING.put(activity, Boolean.TRUE);
                View decor = activity.getWindow().getDecorView();
                decor.getViewTreeObserver().addOnGlobalLayoutListener(() -> apply(activity));
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean capsuleIntact(Activity activity, View bar, boolean night) {
        // Visibility is NOT checked: hiding/translating the bar while
        // scrolling must not trigger a full hierarchy scan per layout
        // pass (120fps scroll throttle). Hidden but styled = intact.
        if (bar == null || bar.getParent() == null || !bar.isAttachedToWindow()) return false;
        if (bar.getBackground() != OUR_BG.get(bar)) return false;
        // Translation ignored: Maps translates the bar on sheet drag /
        // hide-show; treating that as broken re-scanned the whole
        // hierarchy every layout pass and stuttered the sheet (1.0.71).
        if (!Boolean.valueOf(night).equals(STYLED_NIGHT.get(bar))) return false;
        ViewGroup.LayoutParams lp = bar.getLayoutParams();
        if (lp == null || lp.height != dp(activity, 62)) return false;
        if (lp instanceof MarginLayoutParams) {
            MarginLayoutParams mlp = (MarginLayoutParams) lp;
            if (mlp.leftMargin != dp(activity, 44) || mlp.rightMargin != dp(activity, 44)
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
        if (applying) return;
        long now = System.currentTimeMillis();
        boolean night = isNight(activity);
        boolean nightChanged = LAST_NIGHT.get(activity) != null
                && LAST_NIGHT.get(activity) != night;
        LAST_NIGHT.put(activity, night);
        View styledBar = STYLED_BAR.get(activity);
        boolean intact = !nightChanged && capsuleIntact(activity, styledBar, night);
        if (intact) {
            // Bar is fine. Still service All inboxes (Gmail) and an
            // honest periodic dump refresh; neither may be skipped
            // just because the capsule is already styled.
            boolean dumpDue = dumpPatched() && (LAST_DUMP_AT.get(activity) == null
                    || now - LAST_DUMP_AT.get(activity) >= 2000);
            if (!allInboxesPending(activity) && !dumpDue) {
                // No periodic controls rescan: collecting the whole
                // hierarchy every 800ms stuttered sheet drag and map
                // swipe on device (1.0.71). Controls are styled on the
                // scheduled resume passes and each chip repaints only
                // itself from its own layout listener after a rebind.
                return;
            }
            Long last = LAST_APPLY.get(activity);
            if (!dumpDue && last != null && now - last < 300) return;
        } else if (!nightChanged) {
            // No bar styled yet: throttle full hierarchy scans only.
            // A styled-but-broken bar (Gmail recreates hub_tabs_nav per
            // tab, Maps resets bottom_nav params) re-styles immediately
            // on this layout pass, never inside a throttle window.
            Long last = LAST_APPLY.get(activity);
            if (last != null && now - last < 400) return; // throttle full scans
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
        styleGlassControls(activity, all);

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
            dump.append("== top/right hierarchy ==\n");
            int dumpLines = 0;
            for (View v : all) {
                if (dumpLines >= 220) break;
                int[] loc = new int[2];
                v.getLocationOnScreen(loc);
                boolean topArea = loc[1] < rootH / 3;
                boolean rightArea = loc[0] > rootW * 0.6f;
                if ((!topArea && !rightArea) || v.getHeight() == 0 || v.getWidth() == 0) continue;
                String txt = v instanceof TextView && ((TextView) v).getText() != null
                        ? ((TextView) v).getText().toString() : "";
                dump.append(v.getClass().getName())
                        .append(" id=").append(idName(v))
                        .append(" desc=").append(String.valueOf(v.getContentDescription()))
                        .append(" text=").append(txt)
                        .append(" bounds=[").append(loc[0]).append(',').append(loc[1])
                        .append(',').append(loc[0] + v.getWidth()).append(',')
                        .append(loc[1] + v.getHeight()).append("]")
                        .append(" bg=").append(v.getBackground() == null ? "null"
                                : v.getBackground().getClass().getName())
                        .append(" click=").append(v.isClickable())
                        .append(" ours=").append(v.getBackground() != null
                                && v.getBackground() == ALPHA_BG.get(v))
                        .append('\n');
                dumpLines++;
            }
            View sb = STYLED_BAR.get(activity);
            dump.append("styledBar=").append(sb == null ? "none" : sb.getClass().getName()
                    + " bounds=" + boundsOf(sb) + " paddingTop=" + sb.getPaddingTop()
                    + " paddingBottom=" + sb.getPaddingBottom()).append('\n');
            dump.append("allInboxesPending=").append(allInboxesPending(activity)).append('\n');
            dump.append("== scroll geometry log ==\n").append(SCROLL_LOG);
            String dumpText = dump.toString();
            if (!dumpText.equals(LAST_DUMP.get(activity))) {
                LAST_DUMP.put(activity, dumpText);
                LAST_DUMP_AT.put(activity, System.currentTimeMillis());
                writeDump(activity, dumpText);
            }
        }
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


    /**
     * BOS glass controls (fixed 2026-12-27 after device screenshots):
     * search bar, suggestion chips, layers/compass/location buttons and
     * the directions FAB keep their ORIGINAL shape and colours; only the
     * alpha of their own background drawable is lowered (212, directions
     * 205 - a little denser than the bottom capsule ~195, more
     * transparent than the previous 230). No drawn replacement, no dark
     * substrate, no oval: the 1.0.64 version replaced container
     * backgrounds with a dark gradient (system night + Maps light theme)
     * and styled nested containers, which produced the dark bar with an
     * oval inside and chips on a dark tray. Now: nested matches keep the
     * outermost surface only, chips climb only to a chip-sized parent
     * (never the full-width row), a surface without its own background
     * stays stock, and alpha-only works the same in day and night.
     * Compose surfaces without a real View simply do not match.
     */
    private static final WeakHashMap<View, android.graphics.drawable.Drawable> ALPHA_BG =
            new WeakHashMap<>();
    private static final WeakHashMap<View, Boolean> CTRL_NIGHT = new WeakHashMap<>();
    private static long lastControlsAt;

    /** Same design as the bottom capsule, a little denser/darker so the
     *  wide search pill, location button and directions button read as
     *  one family with the capsule but stay readable: capsule alphas
     *  195/185 day, 205/195 night; controls 218/208 day, 224/214 night.
     *  Directions keeps its teal tint at the same density. */
    private static GradientDrawable controlBg(Activity activity, View t, boolean directions,
                                              boolean search) {
        boolean night = isNight(activity);
        int[] colors;
        // Search pill: device-approved 1.0.68 exactly, do not touch.
        // Chips/location/directions read opaque at the same alpha on
        // device (small solid surfaces, bright cyan directions), so
        // they sit just denser than the bottom capsule (205/195 night,
        // 195/185 day) and clearly more translucent than search.
        if (directions) {
            colors = night
                    ? new int[]{Color.argb(224, 38, 150, 165), Color.argb(214, 24, 128, 145)}
                    : new int[]{Color.argb(218, 0, 112, 118), Color.argb(208, 0, 96, 104)};
        } else if (search) {
            colors = night
                    ? new int[]{Color.argb(224, 58, 60, 72), Color.argb(214, 46, 48, 60)}
                    : new int[]{Color.argb(218, 238, 242, 248), Color.argb(208, 222, 230, 240)};
        } else {
            colors = night
                    ? new int[]{Color.argb(224, 58, 60, 72), Color.argb(214, 46, 48, 60)}
                    : new int[]{Color.argb(218, 238, 242, 248), Color.argb(208, 222, 230, 240)};
        }
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, colors);
        bg.setShape(GradientDrawable.RECTANGLE);
        float r = t.getHeight() > 0 ? t.getHeight() / 2f : dp(activity, 28);
        // Side buttons are rounded squares in stock Maps, not pills.
        if (t.getWidth() > 0 && t.getWidth() < dp(activity, 96)) r = t.getWidth() * 0.30f;
        bg.setCornerRadii(new float[]{r, r, r, r, r, r, r, r});
        // No stroke/outline and no backing tray (device verdict
        // 2026-12-27 on 1.0.67): the surface itself is one whole
        // translucent pill, nothing drawn around it.
        return bg;
    }

    /** Clear every tint that can draw an opaque fill over a background:
     *  MaterialCardView card colour, FAB/Chip/MaterialButton/generic
     *  background tint. Transparent state lists, never null: null resets
     *  several of these to the theme default (opaque surface colour),
     *  which is how chips/location/directions stayed solid on device
     *  while the search card went translucent. */
    private static void clearSurfaceTints(View t) {
        String cls = t.getClass().getName();
        android.content.res.ColorStateList clear =
                android.content.res.ColorStateList.valueOf(Color.TRANSPARENT);
        try { t.setBackgroundTintList(clear); } catch (Throwable ignored) { }
        if (cls.contains("MaterialCardView")) {
            try {
                t.getClass().getMethod("setCardBackgroundColor", int.class)
                        .invoke(t, Color.TRANSPARENT);
            } catch (Throwable ignored) { }
            try {
                t.getClass().getMethod("setStrokeWidth", int.class).invoke(t, 0);
            } catch (Throwable ignored) { }
            try {
                t.getClass().getMethod("setCardElevation", float.class).invoke(t, 0f);
            } catch (Throwable ignored) { }
        }
        if (cls.contains("FloatingActionButton")) {
            try {
                t.getClass().getMethod("setBackgroundTintList",
                        android.content.res.ColorStateList.class).invoke(t, clear);
            } catch (Throwable ignored) { }
            try {
                t.getClass().getMethod("setCompatElevation", float.class).invoke(t, 0f);
            } catch (Throwable ignored) { }
        }
        if (cls.contains("Chip")) {
            try {
                t.getClass().getMethod("setChipBackgroundColor",
                        android.content.res.ColorStateList.class).invoke(t, clear);
            } catch (Throwable ignored) { }
            try {
                t.getClass().getMethod("setChipStrokeWidth", float.class).invoke(t, 0f);
            } catch (Throwable ignored) { }
            try {
                t.getClass().getMethod("setChipElevation", float.class).invoke(t, 0f);
            } catch (Throwable ignored) { }
        }
        if (cls.contains("MaterialButton")) {
            try {
                t.getClass().getMethod("setStrokeWidth", int.class).invoke(t, 0);
            } catch (Throwable ignored) { }
        }
        try { t.setElevation(0f); } catch (Throwable ignored) { }
    }

    private static void paintSurface(Activity activity, View t, boolean directions,
                                     boolean search) {
        clearSurfaceTints(t);
        // Dump16 proof: clearSurfaceTints set a TRANSPARENT
        // backgroundTintList, which then tinted our own gradient
        // invisible - search inner GradientDrawable ours=true yet no
        // surface on device, text floating. Reset tint to null (no
        // tint) before setting our background; card/chip/FAB fills
        // are cleared separately in clearSurfaceTints.
        try { t.setBackgroundTintList(null); } catch (Throwable ignored) { }
        GradientDrawable bg = controlBg(activity, t, directions, search);
        t.setBackground(bg);
        t.setClipToOutline(true);
        ALPHA_BG.put(t, bg);
        CTRL_NIGHT.put(t, isNight(activity));
    }

    /** Translucent fill colour matching controlBg, for surfaces whose
     *  own fill property is the real surface (Chip chipBackgroundColor,
     *  CardView cardBackgroundColor): replacing their background
     *  drawable is undone by Maps rebind/state refresh (dump16: chips
     *  back to stock RippleDrawable ours=false, opaque). Setting the
     *  fill colour itself, and re-checking it every pass, survives. */
    private static int controlColor(Activity activity, boolean directions, boolean search) {
        boolean night = isNight(activity);
        // Bos 2026-12-27: FAB/chips exactly like search and the
        // navigation capsule - same surface family, same density as
        // search, a little denser than the bottom capsule, no outline.
        if (directions) return night ? Color.argb(219, 31, 139, 155)
                : Color.argb(213, 0, 104, 112);
        return night ? Color.argb(219, 52, 54, 66)
                : Color.argb(213, 230, 236, 244);
    }

    private static boolean paintFillSurface(Activity activity, View t,
                                            boolean directions, boolean search) {
        String cls = t.getClass().getName();
        int color = controlColor(activity, directions, search);
        try {
            if (cls.contains("Chip")) {
                Object cur = t.getClass().getMethod("getChipBackgroundColor").invoke(t);
                int curColor = cur == null ? 0
                        : ((android.content.res.ColorStateList) cur).getDefaultColor();
                int wantChip = isNight(activity)
                        ? Color.argb(188, 52, 54, 66)
                        : Color.argb(196, 230, 236, 244);
                if (curColor == wantChip
                        && Boolean.valueOf(isNight(activity)).equals(CTRL_NIGHT.get(t))) {
                    return true;
                }
                // Material ChipDrawable composites chipBackgroundColor
                // OVER chipSurfaceColor when shape theming is on
                // (compositeSurfaceBackgroundColor in material-components
                // ChipDrawable): setting only the background left the
                // opaque surface underneath, so chips stayed solid on
                // device through 1.0.64-1.0.71 while search (CardView
                // single fill) went translucent. Set BOTH to the same
                // translucent colour, a little clearer than search so
                // translucency actually reads over the dark map.
                int chipColor = isNight(activity)
                        ? Color.argb(188, 52, 54, 66)
                        : Color.argb(196, 230, 236, 244);
                try {
                    t.getClass().getMethod("setChipSurfaceColor",
                            android.content.res.ColorStateList.class)
                            .invoke(t, android.content.res.ColorStateList.valueOf(chipColor));
                } catch (Throwable ignored) { }
                t.getClass().getMethod("setChipBackgroundColor",
                        android.content.res.ColorStateList.class)
                        .invoke(t, android.content.res.ColorStateList.valueOf(chipColor));
                // Rebind repaint without periodic hierarchy scans: the
                // chip's own layout listener repaints only itself.
                if (!CHIP_LISTENING.containsKey(t)) {
                    CHIP_LISTENING.put(t, Boolean.TRUE);
                    final Activity act = activity;
                    t.addOnLayoutChangeListener((v, l, tp, r, b, ol, ot, orr, ob) -> {
                        try {
                            int want = isNight(act)
                                    ? Color.argb(188, 52, 54, 66)
                                    : Color.argb(196, 230, 236, 244);
                            Object curBg = v.getClass()
                                    .getMethod("getChipBackgroundColor").invoke(v);
                            int curC = curBg == null ? 0
                                    : ((android.content.res.ColorStateList) curBg)
                                            .getDefaultColor();
                            if (curC != want) paintFillSurface(act, v, false, false);
                        } catch (Throwable ignored) { }
                    });
                }
                try { t.getClass().getMethod("setChipStrokeWidth", float.class)
                        .invoke(t, 0f); } catch (Throwable ignored) { }
                try { t.getClass().getMethod("setChipElevation", float.class)
                        .invoke(t, 0f); } catch (Throwable ignored) { }
                try { t.setBackgroundTintList(null); } catch (Throwable ignored) { }
                try { t.setElevation(0f); } catch (Throwable ignored) { }
                ALPHA_BG.put(t, t.getBackground());
                CTRL_NIGHT.put(t, isNight(activity));
                return true;
            }
            if (cls.contains("CardView")) {
                // Search pill as approved in 1.0.68: the CardView itself
                // is the whole translucent surface. Clear inner large
                // backgrounds (1.0.70 painted an inner frame and the
                // pill vanished), set card fill translucent.
                Object cur = t.getClass().getMethod("getCardBackgroundColor").invoke(t);
                int curColor = cur == null ? 0
                        : ((android.content.res.ColorStateList) cur).getDefaultColor();
                if (curColor == color
                        && Boolean.valueOf(isNight(activity)).equals(CTRL_NIGHT.get(t))) {
                    return true;
                }
                List<View> inner = new ArrayList<>();
                if (t instanceof ViewGroup) collect(t, inner, 0);
                for (View child : inner) {
                    if (child == t) continue;
                    if (child.getWidth() >= t.getWidth() * 0.5f
                            && child.getHeight() >= t.getHeight() * 0.5f
                            && child.getBackground() != null) {
                        child.setBackgroundColor(Color.TRANSPARENT);
                        try { child.setBackgroundTintList(null); }
                        catch (Throwable ignored) { }
                    }
                }
                try { t.setBackgroundTintList(null); } catch (Throwable ignored) { }
                t.getClass().getMethod("setCardBackgroundColor",
                        android.content.res.ColorStateList.class)
                        .invoke(t, android.content.res.ColorStateList.valueOf(color));
                try { t.getClass().getMethod("setStrokeWidth", int.class)
                        .invoke(t, 0); } catch (Throwable ignored) { }
                try { t.getClass().getMethod("setCardElevation", float.class)
                        .invoke(t, 0f); } catch (Throwable ignored) { }
                try { t.setElevation(0f); } catch (Throwable ignored) { }
                ALPHA_BG.put(t, t.getBackground());
                CTRL_NIGHT.put(t, isNight(activity));
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static void applyControlBg(Activity activity, View t, boolean directions,
                                       boolean search) {
        boolean night = isNight(activity);
        // Chip/CardView fill surfaces first: re-checked every pass, so a
        // Maps rebind restoring stock fill is repainted within 800ms.
        if (paintFillSurface(activity, t, directions, search)) return;
        if (ALPHA_BG.get(t) != null && t.getBackground() == ALPHA_BG.get(t)
                && Boolean.valueOf(night).equals(CTRL_NIGHT.get(t))) return;
        try {
            // Dump-first (2026-12-27, maps-glass-dump_12): composeViews=0,
            // the real painted surface is usually an INNER view, not the
            // matched container. Location: mylocation_button is a
            // 201x192 container, the opaque white square is its child
            // fab_icon 144x144 (72%/75% of the container) - the old code
            // painted the container and only cleared inner ViewGroups
            // filling >=90%, so fab_icon stayed solid. Layers:
            // location_fab_tutorial_anchor is a plain View at exactly the
            // button bounds - inner clearing only touched ViewGroups.
            // Chips/directions: same shape, inner card/FAB surface with
            // its own tint. So: find the largest inner surface with its
            // own background (50-100% of the target), paint THAT, and
            // clear backgrounds/tints of the target and every other
            // large descendant (any View, not only ViewGroup).
            List<View> inner = new ArrayList<>();
            if (t instanceof ViewGroup) collect(t, inner, 0);
            View surface = null;
            long surfaceArea = 0;
            for (View child : inner) {
                if (child == t || child.getBackground() == null) continue;
                if (child.getWidth() < t.getWidth() * 0.5f
                        || child.getHeight() < t.getHeight() * 0.5f
                        || child.getWidth() > t.getWidth()
                        || child.getHeight() > t.getHeight()) continue;
                long area = (long) child.getWidth() * child.getHeight();
                if (area > surfaceArea) { surfaceArea = area; surface = child; }
            }
            long targetArea = (long) t.getWidth() * t.getHeight();
            boolean paintInner = surface != null && surfaceArea < targetArea * 0.92f;
            View painted = paintInner ? surface : t;
            if (paintInner
                    && ALPHA_BG.get(painted) != null
                    && painted.getBackground() == ALPHA_BG.get(painted)
                    && Boolean.valueOf(night).equals(CTRL_NIGHT.get(painted))) {
                ALPHA_BG.put(t, ALPHA_BG.get(painted));
                CTRL_NIGHT.put(t, night);
                return;
            }
            // Same-size parent backing (tray): clear only, never draw.
            View par = t.getParent() instanceof View ? (View) t.getParent() : null;
            if (par != null && par.getBackground() != null
                    && par.getWidth() <= t.getWidth() + dp(activity, 16)
                    && par.getHeight() <= t.getHeight() + dp(activity, 16)) {
                par.setBackgroundColor(Color.TRANSPARENT);
                clearSurfaceTints(par);
            }
            if (paintInner) {
                t.setBackgroundColor(Color.TRANSPARENT);
                clearSurfaceTints(t);
            }
            for (View child : inner) {
                if (child == t || child == painted) continue;
                if (child.getWidth() >= t.getWidth() * 0.5f
                        && child.getHeight() >= t.getHeight() * 0.5f) {
                    if (child.getBackground() != null) {
                        child.setBackgroundColor(Color.TRANSPARENT);
                    }
                    clearSurfaceTints(child);
                }
            }
            paintSurface(activity, painted, directions, search);
            if (painted != t) {
                ALPHA_BG.put(t, ALPHA_BG.get(painted));
                CTRL_NIGHT.put(t, night);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void styleGlassControls(Activity activity, List<View> all) {
        int rootW = activity.getWindow().getDecorView().getWidth();
        int rootH = activity.getWindow().getDecorView().getHeight();
        String[] chipWords = {"restaurants", "coffee", "groceries", "gas", "hotels",
                "parks", "ресторани", "кава", "продукти", "рестораны", "кофе", "продукты"};
        List<View> targets = new ArrayList<>();
        List<Integer> alphas = new ArrayList<>();
        List<Boolean> pillDesign = new ArrayList<>();
        List<Boolean> dirFlags = new ArrayList<>();
        List<Boolean> searchFlags = new ArrayList<>();
        for (View v : all) {
            if (v.getVisibility() != View.VISIBLE || v.getWidth() == 0) continue;
            String id = idName(v).toLowerCase(Locale.ROOT);
            String desc = v.getContentDescription() == null ? ""
                    : v.getContentDescription().toString().toLowerCase(Locale.ROOT);
            String text = v instanceof TextView && ((TextView) v).getText() != null
                    ? ((TextView) v).getText().toString().toLowerCase(Locale.ROOT) : "";
            int[] loc = new int[2];
            v.getLocationOnScreen(loc);
            int w = v.getWidth(), h = v.getHeight();
            boolean searchText = text.equals("search here") || desc.contains("search here");
            boolean search = ((id.contains("search") || searchText)
                    && loc[1] < rootH / 3 && h >= dp(activity, 28) && h <= dp(activity, 76)
                    && w > rootW / 3);
            boolean chip = false;
            for (String word : chipWords) if (text.equals(word) || desc.equals(word)) chip = true;
            // Dump16: real chips are material Chip views, desc
            // "Search for Parks" etc, bounds height 144px.
            if (v.getClass().getName().contains("Chip")
                    && desc.startsWith("search for ")) chip = true;
            // Chip label TextView is only ~20dp tall; requiring 28dp
            // here meant Parks/Restaurants/Groceries never matched on
            // device (1.0.68 screenshot: chips solid, search glass).
            chip = chip && loc[1] < rootH / 3 && h >= dp(activity, 14)
                    && h <= dp(activity, 64) && w <= rootW / 2;
            boolean location = (id.contains("mylocation") || id.contains("location_fab")
                    || id.equals("fab_icon")
                    || id.contains("compass") || desc.contains("re-center")
                    || desc.contains("my location") || desc.contains("compass"))
                    && loc[0] > rootW * 0.6f && w >= dp(activity, 36)
                    && w <= dp(activity, 88) && h >= dp(activity, 36) && h <= dp(activity, 88);
            boolean side = (id.contains("layers") || desc.contains("layers"))
                    && loc[0] > rootW * 0.7f && w >= dp(activity, 36)
                    && w <= dp(activity, 80) && h >= dp(activity, 36) && h <= dp(activity, 80);
            boolean directions = (id.contains("directions") || id.contains("route_fab")
                    || desc.contains("directions"))
                    && loc[1] > rootH / 2 && w >= dp(activity, 44) && w <= dp(activity, 88)
                    && h >= dp(activity, 44) && h <= dp(activity, 88);
            // Right-edge square-button fallback (layers / location /
            // directions): ids and descriptions vary by Maps version,
            // geometry does not. Clickable, button-sized, flush to the
            // right edge, below the search row and above the capsule.
            // The lowest such button in the lower half is directions
            // (teal), the rest are neutral glass. Profile avatar sits
            // in the search row (excluded by y), bottom capsule is
            // wide (excluded by size).
            boolean rightBtn = v.isClickable()
                    && w >= dp(activity, 40) && w <= dp(activity, 76)
                    && h >= dp(activity, 40) && h <= dp(activity, 76)
                    && loc[0] + w > rootW - dp(activity, 28)
                    && loc[1] > rootH / 6 && loc[1] < rootH - dp(activity, 110);
            if (rightBtn && !location && !side) {
                // Device geometry: location ~78% height, directions ~86%.
                if (loc[1] > rootH * 0.82f) directions = true;
                else if (loc[1] > rootH / 2) location = true;
                else side = true;
            }
            if (!search && !chip && !side && !location && !directions) continue;
            View target = v;
            if (search) {
                // The search pill ITSELF, whole and translucent. Stop at
                // the FIRST wide surface with its own background/card;
                // never keep climbing to the taller container around it.
                // 1.0.67 climbed to that container and painted a glass
                // tray behind the still-opaque inner pill (device
                // screenshots 2026-12-27) - exactly what Bos rejected.
                // Dump16: search_omnibox_text_box inside inner frames
                // inside androidx CardView [18,117,1062,315]. The
                // CardView is the approved 1.0.68 pill surface; 1.0.70
                // stopped at an inner frame and the pill vanished.
                // Climb to the CardView itself, height up to 84dp.
                View cur = v;
                target = null;
                for (int i = 0; i < 6; i++) {
                    if (cur.getClass().getName().contains("CardView")
                            && cur.getWidth() > rootW / 2
                            && cur.getHeight() >= dp(activity, 36)
                            && cur.getHeight() <= dp(activity, 84)) {
                        target = cur;
                        break;
                    }
                    if (!(cur.getParent() instanceof View)) break;
                    View parent = (View) cur.getParent();
                    if (parent.getHeight() > dp(activity, 84)) break;
                    cur = parent;
                }
                if (target == null) {
                    cur = v;
                    for (int i = 0; i < 5; i++) {
                        if (cur.getBackground() != null
                                && cur.getWidth() > rootW / 2
                                && cur.getHeight() >= dp(activity, 36)
                                && cur.getHeight() <= dp(activity, 62)) {
                            target = cur;
                            break;
                        }
                        if (!(cur.getParent() instanceof View)) break;
                        View parent = (View) cur.getParent();
                        if (parent.getHeight() > dp(activity, 62)) break;
                        cur = parent;
                    }
                }
                if (target == null) continue;
            } else if (chip) {
                // Chip itself only, never the row/tray holding all chips.
                View cur = v;
                target = null;
                for (int i = 0; i < 5; i++) {
                    boolean surface = true;
                    if (surface && cur.getHeight() >= dp(activity, 32)
                            && cur.getHeight() <= dp(activity, 64)
                            && cur.getWidth() <= w + dp(activity, 96)
                            && cur.getWidth() <= rootW / 2) {
                        target = cur;
                        break;
                    }
                    if (!(cur.getParent() instanceof View)) break;
                    View parent = (View) cur.getParent();
                    if (parent.getWidth() > w + dp(activity, 96)
                            || parent.getHeight() > dp(activity, 64)) break;
                    cur = parent;
                }
                if (target == null) continue;
            } else if (side || location || directions) {
                // Button itself only, no backing around it: stop at the
                // first button-sized surface, never a larger container.
                View cur = v;
                target = null;
                for (int i = 0; i < 4; i++) {
                    boolean surface = true;
                    if (surface && cur.getWidth() >= dp(activity, 36)
                            && cur.getWidth() <= dp(activity, 88)
                            && cur.getHeight() >= dp(activity, 36)
                            && cur.getHeight() <= dp(activity, 88)) {
                        target = cur;
                        break;
                    }
                    if (!(cur.getParent() instanceof View)) break;
                    View parent = (View) cur.getParent();
                    if (parent.getWidth() > dp(activity, 88)
                            || parent.getHeight() > dp(activity, 88)) break;
                    cur = parent;
                }
                if (target == null) continue;
            }
            boolean pill = search || chip || side || location || directions;
            if (!pill && target.getBackground() == null) continue;
            if (!targets.contains(target)) {
                targets.add(target);
                alphas.add(212);
                pillDesign.add(pill);
                dirFlags.add(directions);
                searchFlags.add(search);
            }
        }
        for (int i = 0; i < targets.size(); i++) {
            View t = targets.get(i);
            boolean nested = false;
            for (View other : targets) {
                if (other == t) continue;
                View p = t.getParent() instanceof View ? (View) t.getParent() : null;
                while (p != null) {
                    if (p == other) { nested = true; break; }
                    p = p.getParent() instanceof View ? (View) p.getParent() : null;
                }
                if (nested) break;
            }
            if (nested) continue;
            if (pillDesign.get(i)) {
                applyControlBg(activity, t, dirFlags.get(i), searchFlags.get(i));
                continue;
            }
            // Chips/layers: unchanged alpha-only behaviour from 1.0.65.
            android.graphics.drawable.Drawable bg = t.getBackground();
            if (bg == null) continue;
            if (ALPHA_BG.get(t) == bg) {
                if (bg.getAlpha() != alphas.get(i)) bg.setAlpha(alphas.get(i));
                continue;
            }
            try {
                android.graphics.drawable.Drawable copy = bg.mutate();
                copy.setAlpha(alphas.get(i));
                t.setBackground(copy);
                ALPHA_BG.put(t, copy);
            } catch (Throwable ignored) {
            }
        }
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
                || (((MarginLayoutParams) currentLp).leftMargin == dp(activity, 44)
                && ((MarginLayoutParams) currentLp).rightMargin == dp(activity, 44)
                && ((MarginLayoutParams) currentLp).bottomMargin == dp(activity, 12));
        if (Boolean.TRUE.equals(STYLED.get(bar))
                && Boolean.valueOf(night).equals(STYLED_NIGHT.get(bar))
                && bar.getBackground() == OUR_BG.get(bar)
                && marginsOk) {
            STYLED_BAR.put(activity, bar);
            return;
        }
        STYLED_NIGHT.put(bar, night);
        // Night dump 2026-12-27: footer [132,2120,1212,2354], bottom_nav
        // [264,2126,1080,2312] vs day footer [0..1080], bar [132..948]:
        // the whole footer was offset +44dp at night (stale translationX
        // from the no-margins branch and/or a parent offset Maps applies
        // on theme recreation), shifting the capsule right off-centre.
        // Clear translations on the bar and full-width parents, and any
        // left/start margin on a full-width parent, so gravity+margins
        // centre it exactly as in day mode.
        bar.setTranslationX(0f);
        bar.setTranslationY(0f);
        {
            int rootW0 = activity.getWindow().getDecorView().getWidth();
            View par = bar.getParent() instanceof View ? (View) bar.getParent() : null;
            for (int i = 0; i < 3 && par != null; i++) {
                if (rootW0 > 0 && par.getWidth() >= rootW0 - dp(activity, 8)) {
                    par.setTranslationX(0f);
                    ViewGroup.LayoutParams plp = par.getLayoutParams();
                    if (plp instanceof MarginLayoutParams) {
                        MarginLayoutParams pmlp = (MarginLayoutParams) plp;
                        if (pmlp.leftMargin != 0 || pmlp.rightMargin != 0) {
                            pmlp.leftMargin = 0;
                            pmlp.rightMargin = 0;
                            par.setLayoutParams(pmlp);
                        }
                    }
                }
                par = par.getParent() instanceof View ? (View) par.getParent() : null;
            }
        }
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

        View parent = bar.getParent() instanceof View ? (View) bar.getParent() : null;
        for (int i = 0; i < 2 && parent instanceof ViewGroup; i++) {
            ((ViewGroup) parent).setClipChildren(false);
            if (parent.getHeight() <= bar.getHeight() + dp(activity, 40)) {
                parent.setBackgroundColor(Color.TRANSPARENT);
            }
            parent = parent.getParent() instanceof View ? (View) parent.getParent() : null;
        }
        // Compact Telegram/YouTube height: tighter padding, smaller labels.
        // Extra top padding centres the icons vertically in the capsule:
        // device verdict 1.0.11 was icons sitting slightly high.
        bar.setPadding(bar.getPaddingLeft(), dp(activity, 8),
                bar.getPaddingRight(), dp(activity, 2));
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
            if (mlp.leftMargin != dp(activity, 44)
                    || mlp.rightMargin != dp(activity, 44)
                    || mlp.bottomMargin != dp(activity, 12)) {
                mlp.leftMargin = dp(activity, 44);
                mlp.rightMargin = dp(activity, 44);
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
                lp.width = rootW - dp(activity, 88);
                if (lp instanceof FrameLayout.LayoutParams) {
                    ((FrameLayout.LayoutParams) lp).gravity =
                            Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
                }
                bar.setLayoutParams(lp);
            }
            bar.setTranslationX(0f);
            bar.setTranslationY(0f);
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
