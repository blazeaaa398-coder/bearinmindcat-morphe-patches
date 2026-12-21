package org.ungoogled.gmail;

import android.app.Activity;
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
import android.view.View;
import android.view.ViewGroup;
import android.view.Choreographer;
import android.view.ViewGroup.MarginLayoutParams;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileWriter;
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
 *  3. Compose: tab labels in the semantics (accessibility) tree; a
 *     non-clickable capsule overlay is floated over their union bounds.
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
    private static final WeakHashMap<View, Boolean> LIFTED = new WeakHashMap<>();
    private static final WeakHashMap<Activity, java.util.List<WeakReference<View>>> COMPOSE_VIEWS = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Integer> LAST_PILL_TOP = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Long> LAST_MOVE_AT = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Boolean> FRAME_LOOP = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Long> SETTLE_TOKEN = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Boolean> TRACKING = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Boolean> LAST_NIGHT = new WeakHashMap<>();
    private static boolean installed;
    private static boolean applying;
    private static final List<Rect> ITEMS = new ArrayList<>();
    private static final Rect SELECTED = new Rect();
    private static boolean allInboxesDone;
    /** Scroll-geometry ring log, only filled when the diagnostic dump patch is on. */
    private static final StringBuilder SCROLL_LOG = new StringBuilder();
    private static String lastScrollLine = "";
    private static int allInboxesAttempts;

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
                @Override public void onActivityCreated(Activity a, Bundle b) { }
                @Override public void onActivityStarted(Activity a) { }
                @Override public void onActivityResumed(Activity a) { schedule(a); }
                @Override public void onActivityPaused(Activity a) { FRAME_LOOP.put(a, Boolean.FALSE); }
                @Override public void onActivityStopped(Activity a) { }
                @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
                @Override public void onActivityDestroyed(Activity a) { LISTENING.remove(a); }
            });
        } catch (Throwable ignored) {
        }
    }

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
                if (!Boolean.TRUE.equals(TRACKING.get(activity))) {
                    TRACKING.put(activity, Boolean.TRUE);
                    // Per-frame tracking: Gmail/Maps translate the Compose
                    // bar while scrolling (hide/show). The throttled
                    // layout pass lagged behind that animation, so the
                    // capsule visibly shifted/snapped after a fast scroll.
                    // Repositioning in pre-draw, same frame, keeps the
                    // capsule glued to the real tab bounds.
                    decor.getViewTreeObserver().addOnPreDrawListener(() -> {
                        trackBar(activity);
                        scheduleSettle(activity);
                        return true;
                    });
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static synchronized void apply(Activity activity) {
        if (applying) return;
        long now = System.currentTimeMillis();
        Long last = LAST_APPLY.get(activity);
        boolean night = isNight(activity);
        boolean nightChanged = LAST_NIGHT.get(activity) != null
                && LAST_NIGHT.get(activity) != night;
        LAST_NIGHT.put(activity, night);
        if (!nightChanged && last != null && now - last < 400) return;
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
        restoreAllInboxes(activity, all);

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
            dump.append("applied=view-pill class=").append(best.getClass().getName())
                    .append(" id=").append(idName(best))
                    .append(" bounds=").append(boundsOf(best)).append('\n');
            applied = true;
            // Only lift FABs on a later pass, once the capsule margins have
            // laid out: an anchored FAB follows the bar by itself and must
            // not be lifted twice.
            if (wasStyled) liftFabs(activity, all, capsuleTop, dump);
        }

        if (!applied) {
            Rect union = new Rect();
            ITEMS.clear();
            SELECTED.setEmpty();
            Set<String> found = new HashSet<>();
            for (View compose : composeViews) {
                AccessibilityNodeInfo root = null;
                try {
                    root = compose.createAccessibilityNodeInfo();
                    if (root != null) scanSemantics(activity, root, rootH, union, found, dump, 0);
                } catch (Throwable ignored) {
                } finally {
                    if (root != null) root.recycle();
                }
            }
            dump.append("semanticsLabels=").append(found)
                    .append(" union=").append(union.toShortString()).append('\n');
            if (found.size() >= 2 && !union.isEmpty()) {
                installOverlay(activity, decor, union, new ArrayList<>(ITEMS), rootW, rootH);
                int pillH = Math.max(dp(activity, 54),
                        Math.min(dp(activity, 68), union.height() + dp(activity, 8)));
                dump.append("applied=compose-capsule-overlay union=")
                        .append(union.toShortString())
                        .append(" pillH=").append(pillH)
                        .append(" pillTop=").append(union.centerY() - pillH / 2)
                        .append(" iconCenterY=").append(union.centerY())
                        .append(" centerDelta=0").append('\n');
                applied = true;
            }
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
            dump.append("== scroll geometry log ==\n").append(SCROLL_LOG);
            writeDump(activity, dump.toString());
        }
    }


    /**
     * Gmail has no setting to default to All inboxes and forgets it on
     * relaunch. On a launcher open only, once per process, select it via
     * the drawer (view or Compose semantics). Notification/deep-link
     * opens are left alone. No data leaves the device.
     */
    private static void restoreAllInboxes(Activity activity, List<View> all) {
        if (allInboxesDone || allInboxesAttempts > 6) return;
        try {
            String action = activity.getIntent() != null ? activity.getIntent().getAction() : null;
            if (action != null && !action.contains("MAIN")) { allInboxesDone = true; return; }
            allInboxesAttempts++;
            for (View v : all) {
                String text = v instanceof TextView && ((TextView) v).getText() != null
                        ? ((TextView) v).getText().toString() : "";
                String desc = v.getContentDescription() != null
                        ? v.getContentDescription().toString() : "";
                if (isAllInboxes(text) || isAllInboxes(desc)) {
                    View target = v;
                    while (target != null && !target.isClickable()
                            && target.getParent() instanceof View) {
                        target = (View) target.getParent();
                    }
                    if (target != null && target.performClick()) { allInboxesDone = true; return; }
                }
            }
            for (View v : all) {
                if (!v.getClass().getName().contains("AndroidComposeView")) continue;
                AccessibilityNodeInfo rootNode = null;
                try {
                    rootNode = v.createAccessibilityNodeInfo();
                    if (rootNode != null && clickSemantics(rootNode, 0)) {
                        allInboxesDone = true; return;
                    }
                } catch (Throwable ignored) {
                } finally { if (rootNode != null) rootNode.recycle(); }
            }
            if (allInboxesAttempts == 2) {
                for (View v : all) {
                    String desc = v.getContentDescription() != null
                            ? v.getContentDescription().toString().toLowerCase(Locale.ROOT) : "";
                    if (desc.contains("navigation drawer") || desc.contains("open drawer")
                            || desc.equals("menu")) { v.performClick(); return; }
                }
            }
        } catch (Throwable ignored) {
        }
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
                if (pb.height() >= dp(activity, 40) && pb.height() <= dp(activity, 96)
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

    /** Floating pill on the real bar View: margins, rounded, translucent. */
    private static void styleBar(Activity activity, View bar) {
        boolean night = isNight(activity);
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
        bar.setPadding(bar.getPaddingLeft(), dp(activity, 2),
                bar.getPaddingRight(), dp(activity, 2));
        List<View> inner = new ArrayList<>();
        collect(bar, inner, 0);
        for (View child : inner) {
            child.setPadding(child.getPaddingLeft(), Math.min(child.getPaddingTop(), dp(activity, 2)),
                    child.getPaddingRight(), Math.min(child.getPaddingBottom(), dp(activity, 2)));
            if (child instanceof TextView) {
                ((TextView) child).setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                ((TextView) child).setIncludeFontPadding(false);
            }
        }
        ViewGroup.LayoutParams lp = bar.getLayoutParams();
        if (lp != null && bar.getHeight() > dp(activity, 64)) lp.height = dp(activity, 62);
        if (lp instanceof MarginLayoutParams) {
            MarginLayoutParams mlp = (MarginLayoutParams) lp;
            // Narrower Telegram-like capsule, centred.
            mlp.leftMargin = dp(activity, 44);
            mlp.rightMargin = dp(activity, 44);
            mlp.bottomMargin = dp(activity, 12);
            bar.setLayoutParams(mlp);
        } else if (lp != null) {
            // No margins available: shrink width and centre so the bar
            // still floats instead of staying stock full-width (Maps light).
            int rootW = activity.getWindow().getDecorView().getWidth();
            if (rootW > 0) {
                lp.width = rootW - dp(activity, 88);
                bar.setLayoutParams(lp);
                bar.setTranslationX(dp(activity, 44));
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
        int[] g = pillGeometry(activity, union, items, rootW);
        overlay.setVisibility(View.VISIBLE);
        overlay.configure(isNight(activity), themeBackground(activity),
                g[0], g[1], g[2], g[3], g[4], new Rect(SELECTED));
        overlay.bringToFront();
    }

    /**
     * Same-frame scroll tracking, v2. Root causes of the remaining slip
     * after 1.0.7, from the device screenshots (capsule dropped ~35dp
     * below the icons, double outline, light and dark):
     *  1. Tracking scanned only ONE ComposeView, the last one found in
     *     the hierarchy. Gmail hosts several ComposeViews (list, search,
     *     drawer, bar); when the stored one was not the bar's, semantics
     *     came back empty and the capsule kept its last translated
     *     geometry forever. Now every ComposeView is scanned and merged.
     *  2. Pre-draw tracking stops when frames stop. The final settle of
     *     the hide/show translate could land after the last pre-draw,
     *     leaving stale geometry on screen. Now movement starts a
     *     Choreographer loop (callbacks run before draw traversal, so
     *     invalidate lands in the same frame) that follows for 1.2s
     *     after the last movement, plus a debounced settle check.
     *  3. The hide threshold hid the capsule while icons were still
     *     visible; now it follows until the tab tops leave the screen.
     */
    private static void trackBar(Activity activity) {
        try {
            View decor = activity.getWindow().getDecorView();
            CapsuleOverlay overlay = findOverlay(decor);
            if (overlay == null) return;
            java.util.List<WeakReference<View>> refs = COMPOSE_VIEWS.get(activity);
            if (refs == null || refs.isEmpty()) return;
            int rootH = decor.getHeight();
            int rootW = decor.getWidth();
            if (rootH == 0 || rootW == 0) return;
            Rect union = new Rect();
            ITEMS.clear();
            SELECTED.setEmpty();
            Set<String> found = new HashSet<>();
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
            logScroll("track found=" + found + " union=" + union.toShortString()
                    + " rootH=" + rootH + " overlayVis=" + overlay.getVisibility());
            if (found.size() < 2 || union.isEmpty()) {
                // Semantics lost (bar hidden/removed): hide with it
                // instead of leaving a dropped capsule on screen. A
                // later apply pass reinstalls when the bar returns.
                if (overlay.getVisibility() != View.INVISIBLE) {
                    overlay.setVisibility(View.INVISIBLE);
                }
                return;
            }
            if (union.top > rootH - dp(activity, 8)) {
                if (overlay.getVisibility() != View.INVISIBLE) {
                    overlay.setVisibility(View.INVISIBLE);
                }
                return;
            }
            int[] g = pillGeometry(activity, union, new ArrayList<>(ITEMS), rootW);
            logScroll("pill left=" + g[0] + " right=" + g[1] + " top=" + g[2]
                    + " bottom=" + g[3] + " eraseTop=" + g[4]
                    + " union=" + union.toShortString()
                    + " items=" + ITEMS + " selected=" + SELECTED.toShortString());
            Integer lastTop = LAST_PILL_TOP.get(activity);
            if (lastTop == null || lastTop != g[2]) {
                LAST_PILL_TOP.put(activity, g[2]);
                LAST_MOVE_AT.put(activity, System.currentTimeMillis());
                startFrameLoop(activity);
                scheduleSettle(activity);
            }
            if (overlay.getVisibility() != View.VISIBLE) {
                overlay.setVisibility(View.VISIBLE);
            }
            overlay.configure(isNight(activity), themeBackground(activity),
                    g[0], g[1], g[2], g[3], g[4], new Rect(SELECTED));
        } catch (Throwable ignored) {
        }
    }

    /** Per-frame follow while the bar is moving; stops 1.2s after settle. */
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

    /** Debounced final-position check after scroll/animation frames end. */
    private static void scheduleSettle(Activity activity) {
        long token = System.currentTimeMillis();
        SETTLE_TOKEN.put(activity, token);
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            Long current = SETTLE_TOKEN.get(activity);
            if (current != null && current == token) {
                trackBar(activity);
                if (dumpPatched()) {
                    writeDump(activity, "glass-bar-dump scroll settle\n"
                            + "== scroll geometry log ==\n" + SCROLL_LOG);
                }
                // If semantics were lost, a fresh apply pass rediscovers
                // the bar and its ComposeViews instead of staying stale.
                View decor = activity.getWindow().getDecorView();
                CapsuleOverlay overlay = findOverlay(decor);
                if (overlay != null
                        && overlay.getVisibility() != View.VISIBLE) {
                    LAST_APPLY.remove(activity);
                    apply(activity);
                }
            }
        }, 380);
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
