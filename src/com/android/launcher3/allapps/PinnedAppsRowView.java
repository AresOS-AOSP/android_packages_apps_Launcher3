/*
 * Copyright (C) 2026 VoltageOS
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
package com.android.launcher3.allapps;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Process;
import android.os.UserHandle;
import android.util.AttributeSet;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

import com.android.launcher3.BubbleTextView;
import com.android.launcher3.DeviceProfile;
import com.android.launcher3.Launcher;
import com.android.launcher3.R;
import com.android.launcher3.anim.AlphaUpdateListener;
import com.android.launcher3.model.data.AppInfo;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class PinnedAppsRowView extends HorizontalScrollView implements FloatingHeaderRow,
        SharedPreferences.OnSharedPreferenceChangeListener, AllAppsStore.OnUpdateListener,
        DeviceProfile.OnDeviceProfileChangeListener {

    private boolean mIsReloading;
    private int mExpectedHeight;
    private Launcher mLauncher;
    private AllAppsStore mAppsStore;
    private FloatingHeaderView mParent;
    private LinearLayout mContainer;

    public PinnedAppsRowView(Context context) {
        this(context, null);
    }

    public PinnedAppsRowView(Context context, AttributeSet attrs) {
        super(context, attrs);

        Context c = context;
        while (c != null) {
            if (c instanceof Launcher) {
                mLauncher = (Launcher) c;
                break;
            }
            if (c instanceof android.content.ContextWrapper) {
                c = ((android.content.ContextWrapper) c).getBaseContext();
            } else {
                break;
            }
        }

        if (mLauncher == null) {
            setVisibility(View.GONE);
        } else {
            mAppsStore = mLauncher.getActivityComponent().getAppsStore();
        }

        setFillViewport(true);
        setHorizontalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);

        mContainer = new LinearLayout(context);
        mContainer.setOrientation(LinearLayout.HORIZONTAL);
        addView(mContainer, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        if (mLauncher == null) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            return;
        }

        int width = MeasureSpec.getSize(widthMeasureSpec);
        int availableWidth = width - getPaddingLeft() - getPaddingRight();

        DeviceProfile dp = mLauncher.getDeviceProfile();
        int maxCols = dp.getAllAppsProfile().getNumShownAllAppsColumns();
        int cellHeight = dp.getAllAppsProfile().getCellHeightPx();
        int count = mContainer.getChildCount();

        if (count > 0 && availableWidth > 0 && maxCols > 0) {
            int itemWidth = availableWidth / maxCols;
            for (int i = 0; i < count; i++) {
                View child = mContainer.getChildAt(i);
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) child.getLayoutParams();
                if (lp.width != itemWidth) {
                    lp.width = itemWidth;
                }
                if (lp.height != cellHeight) {
                    lp.height = cellHeight;
                }
            }
        }

        super.onMeasure(widthMeasureSpec,
                MeasureSpec.makeMeasureSpec(getExpectedHeight(), MeasureSpec.EXACTLY));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (mLauncher == null) return;
        mLauncher.getSharedPrefs().registerOnSharedPreferenceChangeListener(this);
        mLauncher.addOnDeviceProfileChangeListener(this);
        if (mAppsStore != null) {
            mAppsStore.addUpdateListener(this);
        }
        reloadPinnedApps();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (mLauncher == null) return;
        mLauncher.getSharedPrefs().unregisterOnSharedPreferenceChangeListener(this);
        mLauncher.removeOnDeviceProfileChangeListener(this);
        if (mAppsStore != null) {
            mAppsStore.removeUpdateListener(this);
            mAppsStore.unregisterIconContainer(mContainer);
        }
    }

    @Override
    public void onDeviceProfileChanged(DeviceProfile dp) {
        if (mLauncher == null) return;
        reloadPinnedApps();
    }

    @Override
    public void onAppsUpdated() {
        if (mLauncher == null) return;
        reloadPinnedApps();
    }

    @Override
    public void setup(FloatingHeaderView parent, FloatingHeaderRow[] allRows, boolean tabsHidden) {
        mParent = parent;
        if (mLauncher != null && !mIsReloading) {
            reloadPinnedApps();
        }
    }

    public void reloadPinnedApps() {
        if (mLauncher == null || mIsReloading) return;
        mIsReloading = true;
        try {
            int prevExpectedHeight = mExpectedHeight;
            SharedPreferences prefs = mLauncher.getSharedPrefs();
            boolean enabled = prefs.getBoolean("pref_pinned_apps_enabled", false);

            Set<String> pinnedComponents = enabled
                    ? prefs.getStringSet("pref_pinned_apps_list", new HashSet<>())
                    : new HashSet<>();

            if (!enabled || pinnedComponents.isEmpty() || mAppsStore == null) {
                clearPinnedRow(prevExpectedHeight);
                return;
            }

            AppInfo[] allApps = mAppsStore.getApps();
            if (allApps.length == 0) {
                clearPinnedRow(prevExpectedHeight);
                return;
            }

            List<AppInfo> pinnedApps = new ArrayList<>();
            UserHandle mainUser = Process.myUserHandle();

            for (AppInfo info : allApps) {
                if (info.componentName != null && mainUser.equals(info.user)
                        && pinnedComponents.contains(info.componentName.flattenToString())) {
                    pinnedApps.add(info);
                }
            }

            // StringSet has no stable order, so sort by label for consistent placement.
            pinnedApps.sort((a, b) -> {
                String titleA = a.title != null ? a.title.toString() : "";
                String titleB = b.title != null ? b.title.toString() : "";
                return titleA.compareToIgnoreCase(titleB);
            });

            int itemsToBind = pinnedApps.size();
            int cellHeight = mLauncher.getDeviceProfile().getAllAppsProfile().getCellHeightPx();

            mContainer.removeAllViews();
            for (int i = 0; i < itemsToBind; i++) {
                BubbleTextView icon = (BubbleTextView) mLauncher.getLayoutInflater().inflate(
                        R.layout.all_apps_pinned_row_icon, mContainer, false);
                icon.applyFromApplicationInfo(pinnedApps.get(i));
                icon.setOnClickListener(mLauncher.getItemOnClickListener());
                icon.setOnLongClickListener(mLauncher.getAllAppsItemLongClickListener());
                icon.setLongPressTimeoutFactor(1f);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, cellHeight);
                mContainer.addView(icon, lp);
            }

            boolean hasItems = itemsToBind > 0;
            mExpectedHeight = hasItems ? getExpectedHeight() : 0;
            setVisibility(hasItems ? View.VISIBLE : View.GONE);
            if (hasItems) {
                mAppsStore.registerIconContainer(mContainer);
            } else {
                mAppsStore.unregisterIconContainer(mContainer);
            }

            if (mParent != null && mExpectedHeight != prevExpectedHeight) {
                mParent.onHeightUpdated();
            }
        } finally {
            mIsReloading = false;
        }
    }

    private void clearPinnedRow(int prevExpectedHeight) {
        mContainer.removeAllViews();
        if (mAppsStore != null) {
            mAppsStore.unregisterIconContainer(mContainer);
        }
        mExpectedHeight = 0;
        setVisibility(View.GONE);
        if (mParent != null && mExpectedHeight != prevExpectedHeight) {
            mParent.onHeightUpdated();
        }
    }

    @Override
    public int getExpectedHeight() {
        if (mLauncher == null || mContainer.getChildCount() == 0) return 0;
        int cellHeight = mLauncher.getDeviceProfile().getAllAppsProfile().getCellHeightPx();
        return cellHeight + getPaddingTop() + getPaddingBottom();
    }

    @Override
    public boolean shouldDraw() {
        return getVisibility() != View.GONE;
    }

    @Override
    public boolean hasVisibleContent() {
        return mContainer.getChildCount() > 0;
    }

    @Override
    public void setVerticalScroll(int scroll, boolean isScrolledOut) {
        if (!isScrolledOut) {
            setTranslationY(scroll);
        }
        setAlpha(isScrolledOut ? 0 : 1);
        if (getVisibility() != View.GONE) {
            AlphaUpdateListener.updateVisibility(this);
        }
    }

    @Override
    public Class<? extends FloatingHeaderRow> getTypeClass() {
        return PinnedAppsRowView.class;
    }

    @Override
    public View getFocusedChild() {
        if (mContainer.getChildCount() > 0) {
            return mContainer.getChildAt(0);
        }
        return null;
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
        if ("pref_pinned_apps_enabled".equals(key) || "pref_pinned_apps_list".equals(key)) {
            if (mLauncher != null) {
                reloadPinnedApps();
            }
        }
    }
}
