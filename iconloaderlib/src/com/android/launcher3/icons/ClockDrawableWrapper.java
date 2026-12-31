/*
 * Copyright (C) 2019 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.launcher3.icons;

import static com.android.launcher3.icons.IconProvider.ATLEAST_T;
import static com.android.launcher3.icons.cache.CacheLookupFlag.DEFAULT_LOOKUP_FLAG;

import android.annotation.TargetApi;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.core.graphics.BlendModeColorFilterCompat;
import androidx.core.graphics.BlendModeCompat;
import androidx.core.util.Supplier;
import com.android.launcher3.icons.cache.CacheLookupFlag;
import com.android.launcher3.icons.mono.ThemedIconDrawable;

import java.util.Calendar;
import java.util.Objects;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

import app.lawnchair.icons.ClockMetadata;
import app.lawnchair.icons.CustomAdaptiveIconDrawable;

/**
 * Wrapper over {@link AdaptiveIconDrawable} to intercept icon flattening logic for dynamic
 * clock icons
 */
public class ClockDrawableWrapper extends CustomAdaptiveIconDrawable implements BitmapInfo.Extender {

    public static boolean sRunningInTest = false;

    private static final String TAG = "ClockDrawableWrapper";

    public static final int MODE_OFF = 0;
    public static final int MODE_MINUTES = 1;
    public static final int MODE_SECONDS = 2;
    private static final int NO_COLOR = -1;

    // Refresh second-hand clocks at wall-clock second boundaries.
    public static final long TICK_MS = TimeUnit.SECONDS.toMillis(1);

    private static final String LAUNCHER_PACKAGE = "com.android.launcher3";
    private static final String ROUND_ICON_METADATA_KEY = LAUNCHER_PACKAGE
            + ".LEVEL_PER_TICK_ICON_ROUND";
    private static final String HOUR_INDEX_METADATA_KEY = LAUNCHER_PACKAGE + ".HOUR_LAYER_INDEX";
    private static final String MINUTE_INDEX_METADATA_KEY = LAUNCHER_PACKAGE
            + ".MINUTE_LAYER_INDEX";
    private static final String SECOND_INDEX_METADATA_KEY = LAUNCHER_PACKAGE
            + ".SECOND_LAYER_INDEX";
    private static final String DEFAULT_HOUR_METADATA_KEY = LAUNCHER_PACKAGE
            + ".DEFAULT_HOUR";
    private static final String DEFAULT_MINUTE_METADATA_KEY = LAUNCHER_PACKAGE
            + ".DEFAULT_MINUTE";
    private static final String DEFAULT_SECOND_METADATA_KEY = LAUNCHER_PACKAGE
            + ".DEFAULT_SECOND";

    /* Number of levels to jump per second for the second hand */
    private static final int LEVELS_PER_SECOND = 10;

    public static final int INVALID_VALUE = -1;

    private final AnimationInfo mAnimationInfo = new AnimationInfo();
    private AnimationInfo mThemeInfo = null;

    private ClockDrawableWrapper(AdaptiveIconDrawable base) {
        super(base.getBackground(), base.getForeground());
    }

    @Override
    public Drawable getMonochrome() {
        if (mThemeInfo == null) {
            return null;
        }
        Drawable d = mThemeInfo.baseDrawableState.newDrawable().mutate();
        if (d instanceof AdaptiveIconDrawable) {
            Drawable mono = ((AdaptiveIconDrawable) d).getForeground();
            mThemeInfo.applyTime(Calendar.getInstance(), (LayerDrawable) mono);
            return mono;
        }
        return null;
    }

    /**
     * Loads and returns the wrapper from the provided package, or returns null
     * if it is unable to load.
     */
    public static ClockDrawableWrapper forPackage(Context context, String pkg, int iconDpi) {
        return forPackage(context, pkg, iconDpi, MODE_SECONDS);
    }

    public static ClockDrawableWrapper forPackage(Context context, String pkg, int iconDpi, int mode) {
        if (mode == MODE_OFF) return null;
        try {
            PackageManager pm = context.getPackageManager();
            ApplicationInfo appInfo =  pm.getApplicationInfo(pkg,
                    PackageManager.MATCH_UNINSTALLED_PACKAGES | PackageManager.GET_META_DATA);
            Resources res = pm.getResourcesForApplication(appInfo);
            return forExtras(appInfo.metaData, resId -> CustomAdaptiveIconDrawable.wrapNonNull(
                Objects.requireNonNull(res.getDrawableForDensity(resId, iconDpi))), mode);
        } catch (Exception e) {
            Log.d(TAG, "Unable to load clock drawable info", e);
        }
        return null;
    }

    public static ClockDrawableWrapper forExtras(
            Bundle metadata, IntFunction<Drawable> drawableProvider) {
        return forExtras(metadata, drawableProvider, MODE_SECONDS);
    }

    public static ClockDrawableWrapper forExtras(
            Bundle metadata, IntFunction<Drawable> drawableProvider, int mode) {
        if (metadata == null || mode == MODE_OFF) {
            return null;
        }
        int drawableId = metadata.getInt(ROUND_ICON_METADATA_KEY, 0);
        if (drawableId == 0) {
            return null;
        }

        int hourLayerIndex = metadata.getInt(HOUR_INDEX_METADATA_KEY, INVALID_VALUE);
        int minuteLayerIndex = metadata.getInt(MINUTE_INDEX_METADATA_KEY, INVALID_VALUE);
        int secondLayerIndex = metadata.getInt(SECOND_INDEX_METADATA_KEY, INVALID_VALUE);

        int defaultHour = metadata.getInt(DEFAULT_HOUR_METADATA_KEY, 0);
        int defaultMinute = metadata.getInt(DEFAULT_MINUTE_METADATA_KEY, 0);
        int defaultSecond = metadata.getInt(DEFAULT_SECOND_METADATA_KEY, 0);

        ClockMetadata clockMetadata = new ClockMetadata(
            hourLayerIndex,
            minuteLayerIndex,
            secondLayerIndex,
            defaultHour,
            defaultMinute,
            defaultSecond
        );
        
        return forMeta(0, clockMetadata, () -> drawableProvider.apply(drawableId), mode);
    }
    
    public static ClockDrawableWrapper forMeta(
        @Deprecated(since = "Not used, kept for compatibility reason.") int targetSdkVersion,
        @NonNull ClockMetadata metadata, Supplier<Drawable> drawableProvider) {
        return forMeta(targetSdkVersion, metadata, drawableProvider, MODE_SECONDS);
    }

    public static ClockDrawableWrapper forMeta(int targetSdkVersion,
            @NonNull ClockMetadata metadata, Supplier<Drawable> drawableProvider, int mode) {
        if (mode == MODE_OFF) return null;
        Drawable original = drawableProvider.get();
        if (original == null) return null;
        Drawable drawable = original.mutate();
        if (!(drawable instanceof AdaptiveIconDrawable)) {
            return null;
        }
        AdaptiveIconDrawable aid = (AdaptiveIconDrawable) drawable;
        if (!(aid.getForeground() instanceof LayerDrawable)
                || aid.getConstantState() == null || aid.getBackground() == null
                || aid.getBackground().getConstantState() == null) return null;

        ClockDrawableWrapper wrapper = new ClockDrawableWrapper(aid);
        AnimationInfo info = wrapper.mAnimationInfo;

        info.hourLayerIndex = metadata.getHourLayerIndex();
        info.minuteLayerIndex = metadata.getMinuteLayerIndex();
        info.secondLayerIndex = metadata.getSecondLayerIndex();

        info.defaultHour = metadata.getDefaultHour();
        info.defaultMinute = metadata.getDefaultMinute();
        info.defaultSecond = metadata.getDefaultSecond();

        LayerDrawable foreground = (LayerDrawable) wrapper.getForeground();
        int layerCount = foreground.getNumberOfLayers();
        if (info.hourLayerIndex < 0 || info.hourLayerIndex >= layerCount) {
            info.hourLayerIndex = INVALID_VALUE;
        }
        if (info.minuteLayerIndex < 0 || info.minuteLayerIndex >= layerCount) {
            info.minuteLayerIndex = INVALID_VALUE;
        }
        if (info.secondLayerIndex < 0 || info.secondLayerIndex >= layerCount) {
            info.secondLayerIndex = INVALID_VALUE;
        }
        // Capture the modified state, so minutes-only icons do not resurrect the second hand
        // when a cached drawable is instantiated on another page.
        Drawable mono = aid instanceof CustomAdaptiveIconDrawable
                ? ((CustomAdaptiveIconDrawable) aid).getMonochrome()
                : ATLEAST_T ? aid.getMonochrome() : null;
        if (mode == MODE_MINUTES && info.secondLayerIndex != INVALID_VALUE) {
            foreground.setDrawable(info.secondLayerIndex, new ColorDrawable(Color.TRANSPARENT));
            if (mono instanceof LayerDrawable
                    && info.secondLayerIndex < ((LayerDrawable) mono).getNumberOfLayers()) {
                ((LayerDrawable) mono).setDrawable(info.secondLayerIndex,
                        new ColorDrawable(Color.TRANSPARENT));
            }
            info.secondLayerIndex = INVALID_VALUE;
        }
        if (info.hourLayerIndex == INVALID_VALUE && info.minuteLayerIndex == INVALID_VALUE
                && info.secondLayerIndex == INVALID_VALUE) return null;
        info.baseDrawableState = drawable.getConstantState();
        if (info.baseDrawableState == null) return null;
        if (mono instanceof LayerDrawable && mono.getConstantState() != null) {
            LayerDrawable layers = (LayerDrawable) mono;
            int count = layers.getNumberOfLayers();
            if ((info.hourLayerIndex == INVALID_VALUE || info.hourLayerIndex < count)
                    && (info.minuteLayerIndex == INVALID_VALUE || info.minuteLayerIndex < count)
                    && (info.secondLayerIndex == INVALID_VALUE || info.secondLayerIndex < count)) {
                wrapper.mThemeInfo = info.copyForIcon(new AdaptiveIconDrawable(
                        new ColorDrawable(Color.WHITE), mono.mutate()));
            }
        }
        info.applyTime(Calendar.getInstance(), foreground);
        return wrapper;
    }

    @Override
    public ClockBitmapInfo getExtendedInfo(Bitmap bitmap, int color,
            BaseIconFactory iconFactory, float normalizationScale) {
        AdaptiveIconDrawable background = new AdaptiveIconDrawable(
                getBackground().getConstantState().newDrawable(), null);
        Bitmap flattenBG = iconFactory.createScaledBitmap(background,
                BaseIconFactory.MODE_HARDWARE_WITH_SHADOW);

        // Preserve animated monochrome layers for independently themed Prime surfaces.
        AnimationInfo themeInfo = mThemeInfo;
        Bitmap themeBG = themeInfo == null ? null : iconFactory.getWhiteShadowLayer();
        return new ClockBitmapInfo(bitmap, color, normalizationScale,
                mAnimationInfo, flattenBG, themeInfo, themeBG);
    }

    @Override
    public void drawForPersistence(Canvas canvas) {
        LayerDrawable foreground = (LayerDrawable) getForeground();
        resetLevel(foreground, mAnimationInfo.hourLayerIndex);
        resetLevel(foreground, mAnimationInfo.minuteLayerIndex);
        resetLevel(foreground, mAnimationInfo.secondLayerIndex);
        draw(canvas);
        mAnimationInfo.applyTime(Calendar.getInstance(), (LayerDrawable) getForeground());
    }

    private void resetLevel(LayerDrawable drawable, int index) {
        if (index != INVALID_VALUE) {
            drawable.getDrawable(index).setLevel(0);
        }
    }

    private static class AnimationInfo {

        public ConstantState baseDrawableState;

        public int hourLayerIndex;
        public int minuteLayerIndex;
        public int secondLayerIndex;
        public int defaultHour;
        public int defaultMinute;
        public int defaultSecond;

        public AnimationInfo copyForIcon(Drawable icon) {
            AnimationInfo result = new AnimationInfo();
            result.baseDrawableState = icon.getConstantState();
            result.defaultHour = defaultHour;
            result.defaultMinute = defaultMinute;
            result.defaultSecond = defaultSecond;
            result.hourLayerIndex = hourLayerIndex;
            result.minuteLayerIndex = minuteLayerIndex;
            result.secondLayerIndex = secondLayerIndex;
            return result;
        }

        boolean applyTime(Calendar time, LayerDrawable foregroundDrawable) {
            time.setTimeZone(TimeZone.getDefault());
            time.setTimeInMillis(System.currentTimeMillis());

            // We need to rotate by the difference from the default time if one is specified.
            int convertedHour = Math.floorMod(time.get(Calendar.HOUR) - defaultHour, 12);
            int convertedMinute = Math.floorMod(time.get(Calendar.MINUTE) - defaultMinute, 60);
            int convertedSecond = Math.floorMod(time.get(Calendar.SECOND) - defaultSecond, 60);

            boolean invalidate = false;
            if (hourLayerIndex != INVALID_VALUE) {
                final Drawable hour = foregroundDrawable.getDrawable(hourLayerIndex);
                if (hour.setLevel(convertedHour * 60 + time.get(Calendar.MINUTE))) {
                    invalidate = true;
                }
            }

            if (minuteLayerIndex != INVALID_VALUE) {
                final Drawable minute = foregroundDrawable.getDrawable(minuteLayerIndex);
                if (minute.setLevel(time.get(Calendar.HOUR) * 60 + convertedMinute)) {
                    invalidate = true;
                }
            }

            if (secondLayerIndex != INVALID_VALUE) {
                final Drawable second = foregroundDrawable.getDrawable(secondLayerIndex);
                if (second.setLevel(convertedSecond * LEVELS_PER_SECOND)) {
                    invalidate = true;
                }
            }

            return invalidate;
        }
    }

    static class ClockBitmapInfo extends BitmapInfo {

        public final float boundsOffset;

        public final AnimationInfo animInfo;
        public final Bitmap mFlattenedBackground;

        public final AnimationInfo themeData;
        public final Bitmap themeBackground;

        ClockBitmapInfo(Bitmap icon, int color, float scale,
                AnimationInfo animInfo, Bitmap background,
                AnimationInfo themeInfo, Bitmap themeBackground) {
            super(icon, color, /* flags */ 0, /* themedBitmap */ null);
            this.boundsOffset = Math.max(ShadowGenerator.BLUR_FACTOR, (1 - scale) / 2);
            this.animInfo = animInfo;
            this.mFlattenedBackground = background;
            this.themeData = themeInfo;
            this.themeBackground = themeBackground;
        }

        @Override
        @TargetApi(Build.VERSION_CODES.TIRAMISU)
        public FastBitmapDrawable newIcon(Context context,
                @DrawableCreationFlags int creationFlags, Path badgeShape) {
            AnimationInfo info;
            Bitmap bg;
            int themedFgColor;
            ColorFilter bgFilter;
            if ((creationFlags & FLAG_THEMED) != 0 && themeData != null) {
                int[] colors = ThemedIconDrawable.getColors(context);
                Drawable tintedDrawable = themeData.baseDrawableState.newDrawable().mutate();
                themedFgColor = colors[1];
                tintedDrawable.setTint(colors[1]);
                info = themeData.copyForIcon(tintedDrawable);
                bg = themeBackground;
                bgFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                        colors[0], BlendModeCompat.SRC_IN);
            } else {
                info = animInfo;
                themedFgColor = NO_COLOR;
                bg = mFlattenedBackground;
                bgFilter = null;
            }
            if (info == null) {
                return super.newIcon(context, creationFlags);
            }
            ClockIconDrawable.ClockConstantState cs = new ClockIconDrawable.ClockConstantState(
                    this, themedFgColor, boundsOffset, info, bg, bgFilter);
            FastBitmapDrawable d = cs.newDrawable();
            applyFlags(context, d, creationFlags, badgeShape);
            return d;
        }

        @Override
        public boolean canPersist() {
            return false;
        }

        @Override
        public BitmapInfo clone() {
            return copyInternalsTo(new ClockBitmapInfo(icon, color,
                    1 - 2 * boundsOffset, animInfo, mFlattenedBackground,
                    themeData, themeBackground));
        }

        @Override
        public CacheLookupFlag getMatchingLookupFlag() {
            return DEFAULT_LOOKUP_FLAG.withThemeIcon(themeData != null);
        }
    }

    private static class ClockIconDrawable extends FastBitmapDrawable implements Runnable {

        // Drive ticks on the UI looper rather than through Drawable.Callback's
        // scheduleDrawable/verifyDrawable path (which varies across surfaces).
        private static final Handler CLOCK_HANDLER = new Handler(Looper.getMainLooper());

        private final Calendar mTime = Calendar.getInstance();
        private boolean mTickScheduled;

        private final float mBoundsOffset;
        private final AnimationInfo mAnimInfo;

        private final Bitmap mBG;
        private final Paint mBgPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final ColorFilter mBgFilter;
        private final int mThemedFgColor;

        private final AdaptiveIconDrawable mFullDrawable;
        private final LayerDrawable mFG;
        private final float mCanvasScale;

        ClockIconDrawable(ClockConstantState cs) {
            super(cs.getBitmapInfo());
            mBoundsOffset = cs.mBoundsOffset;
            mAnimInfo = cs.mAnimInfo;

            mBG = cs.mBG;
            mBgFilter = cs.mBgFilter;
            mBgPaint.setColorFilter(cs.mBgFilter);
            mThemedFgColor = cs.mThemedFgColor;

            mFullDrawable =
                    (AdaptiveIconDrawable) mAnimInfo.baseDrawableState.newDrawable().mutate();
            mFG = (LayerDrawable) mFullDrawable.getForeground();

            // Time needs to be applied here since drawInternal is NOT guaranteed to be called
            // before this foreground drawable is shown on the screen.
            mAnimInfo.applyTime(mTime, mFG);
            mCanvasScale = 1 - 2 * mBoundsOffset;
        }

        @Override
        public void setAlpha(int alpha) {
            super.setAlpha(alpha);
            mBgPaint.setAlpha(alpha);
            mFG.setAlpha(alpha);
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);

            // b/211896569 AdaptiveIcon does not work properly when bounds
            // are not aligned to top/left corner
            mFullDrawable.setBounds(0, 0, bounds.width(), bounds.height());
        }

        @Override
        public void drawInternal(Canvas canvas, Rect bounds) {
            if (mAnimInfo == null) {
                super.drawInternal(canvas, bounds);
                return;
            }
            canvas.drawBitmap(mBG, null, bounds, mBgPaint);

            // prepare and draw the foreground
            mAnimInfo.applyTime(mTime, mFG);
            int saveCount = canvas.save();
            canvas.translate(bounds.left, bounds.top);
            canvas.scale(mCanvasScale, mCanvasScale, bounds.width() / 2, bounds.height() / 2);
            canvas.clipPath(mFullDrawable.getIconMask());
            mFG.draw(canvas);
            canvas.restoreToCount(saveCount);

            scheduleAfterDraw();
        }

        @Override
        public boolean isThemed() {
            return mBgPaint.getColorFilter() != null;
        }

        @Override
        protected void updateFilter() {
            super.updateFilter();
            boolean isDisabled = isDisabled();
            int alpha = isDisabled ? (int) (disabledAlpha * FULLY_OPAQUE) : FULLY_OPAQUE;
            setAlpha(alpha);
            mBgPaint.setColorFilter(isDisabled ? getDisabledColorFilter() : mBgFilter);
            mFG.setColorFilter(isDisabled ? getDisabledColorFilter() : null);
        }

        @Override
        public int getIconColor() {
            return isThemed() ? mThemedFgColor : super.getIconColor();
        }

        @Override
        public void run() {
            mTickScheduled = false;
            Drawable.Callback callback = getCallback();
            if (callback == null) return;

            if (callback instanceof View) {
                View host = (View) callback;
                if (!host.isAttachedToWindow() || !host.isShown()
                        || host.getWindowVisibility() != View.VISIBLE) return;
                // Invalidate the host directly: a TextView or a custom drawer
                // surface may not forward a compound drawable's invalidation.
                // Re-arm only once this icon is actually drawn again. A retained,
                // clipped or hidden page can therefore have at most one pending tick.
                host.invalidate();
            } else if (isVisible()) {
                invalidateSelf();
            }
        }

        @Override
        public boolean setVisible(boolean visible, boolean restart) {
            boolean result = super.setVisible(visible, restart);
            if (!visible) {
                CLOCK_HANDLER.removeCallbacks(this);
                mTickScheduled = false;
            } else if (result || restart) {
                // A previously hidden page may reuse its hardware display list.
                // Force a fresh draw so it resumes ticking without rebinding.
                Drawable.Callback callback = getCallback();
                if (callback instanceof View) {
                    ((View) callback).invalidate();
                } else {
                    invalidateSelf();
                }
            }
            return result;
        }

        private void scheduleAfterDraw() {
            // A draw is the authoritative signal that a clock is being rendered.
            // Avoid global-visible-rect checks during page transitions, and never
            // postpone a pending tick when the view is drawn repeatedly.
            if (mTickScheduled) return;
            Drawable.Callback callback = getCallback();
            if (callback == null) return;
            if (callback instanceof View) {
                View host = (View) callback;
                if (!host.isAttachedToWindow() || !host.isShown()
                        || host.getWindowVisibility() != View.VISIBLE) return;
            } else if (!isVisible()) {
                return;
            }

            final long step = mAnimInfo.secondLayerIndex == INVALID_VALUE
                    ? TimeUnit.MINUTES.toMillis(1) : TICK_MS;
            final long delay = step - Math.floorMod(System.currentTimeMillis(), step);
            mTickScheduled = CLOCK_HANDLER.postDelayed(this, delay);
        }

        @Override
        public FastBitmapConstantState newConstantState() {
            return new ClockConstantState(bitmapInfo, mThemedFgColor, mBoundsOffset,
                    mAnimInfo, mBG, mBgPaint.getColorFilter());
        }

        private static class ClockConstantState extends FastBitmapConstantState {

            private final float mBoundsOffset;
            private final AnimationInfo mAnimInfo;
            private final Bitmap mBG;
            private final ColorFilter mBgFilter;
            private final int mThemedFgColor;

            ClockConstantState(BitmapInfo info, int themedFgColor,
                    float boundsOffset, AnimationInfo animInfo, Bitmap bg, ColorFilter bgFilter) {
                super(info);
                mBoundsOffset = boundsOffset;
                mAnimInfo = animInfo;
                mBG = bg;
                mBgFilter = bgFilter;
                mThemedFgColor = themedFgColor;
            }

            @Override
            public FastBitmapDrawable createDrawable() {
                return new ClockIconDrawable(this);
            }
        }
    }
}
