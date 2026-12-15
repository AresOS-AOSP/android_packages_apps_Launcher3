package com.android.launcher3.customization;

import static com.android.launcher3.util.Executors.MAIN_EXECUTOR;
import static com.android.launcher3.util.Executors.THREAD_POOL_EXECUTOR;

import android.app.ActivityOptions;
import android.app.Fragment;
import android.app.FragmentManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.AttributeSet;
import android.util.Pair;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.preference.Preference;
import androidx.preference.PreferenceFragment;
import androidx.recyclerview.widget.RecyclerView;

import com.android.launcher3.AbstractFloatingView;
import com.android.launcher3.BaseActivity;
import com.android.launcher3.Insettable;
import com.android.launcher3.R;
import com.android.launcher3.icons.pack.IconPackManager;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.settings.preference.IconPackPrefSetter;
import com.android.launcher3.settings.preference.ReloadingListPreference;
import com.android.launcher3.util.AppReloader;
import com.android.launcher3.util.BlurBackgroundHelper;
import com.android.launcher3.util.ComponentKey;
import com.android.launcher3.util.PackageManagerHelper;
import com.android.launcher3.views.AbstractSlideInView;
import com.android.launcher3.views.ActivityContext;

public class InfoBottomSheet extends AbstractSlideInView<BaseActivity> implements Insettable {
    private static final int DEFAULT_CLOSE_DURATION = 200;

    private final FragmentManager mFragmentManager;
    private final BlurBackgroundHelper mBlurBackgroundHelper;
    private final Rect mInsets = new Rect();
    private Rect mSourceBounds;

    public InfoBottomSheet(Context context) {
        this(context, null);
    }

    public InfoBottomSheet(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public InfoBottomSheet(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        mFragmentManager = mActivityContext.getFragmentManager();
        mBlurBackgroundHelper = mActivityContext.getActivityComponent().getBlurBackgroundHelper();
        setWillNotDraw(false);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        mContent = findViewById(R.id.info_bottom_sheet);
        mContent.setBackground(
                getContext().getDrawable(R.drawable.bg_rounded_corner_bottom_sheet).mutate());
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int width = r - l;
        int height = b - t;

        int contentWidth = mContent.getMeasuredWidth();
        int contentLeft = (width - contentWidth - mInsets.left - mInsets.right) / 2 + mInsets.left;
        mContent.layout(contentLeft, height - mContent.getMeasuredHeight(),
                contentLeft + contentWidth, height);

        setTranslationShift(mTranslationShift);
    }

    @Override
    public void setInsets(Rect insets) {
        mInsets.set(insets);
        if (mContent != null) {
            mContent.setPadding(
                    mContent.getPaddingLeft(),
                    mContent.getPaddingTop(),
                    mContent.getPaddingRight(),
                    insets.bottom);
        }
    }

    public void configureBottomSheet(Rect sourceBounds) {
        mSourceBounds = sourceBounds;
    }

    public void populateAndShow(ItemInfo itemInfo) {
        TextView title = findViewById(R.id.title);
        title.setText((itemInfo.title == null || itemInfo.title.isEmpty())
                ? getContext().getString(R.string.app_info_title)
                : itemInfo.title);

        PrefsFragment fragment =
                (PrefsFragment) mFragmentManager.findFragmentById(R.id.sheet_prefs);
        if (fragment != null) {
            fragment.loadForApp(itemInfo, mSourceBounds);
        }

        attachToContainer();
        post(this::applySheetBlur);
        mIsOpen = false;
        animateOpen();
    }

    private void applySheetBlur() {
        if (!isAttachedToWindow()) {
            return;
        }
        Drawable surface = mContent.getBackground();
        if (surface instanceof GradientDrawable) {
            GradientDrawable gd = (GradientDrawable) surface.mutate();
            if (gd.getColor() != null) {
                gd.setColor(mBlurBackgroundHelper.getPopupBlurSurfaceColor(
                        gd.getColor().getDefaultColor()));
            }
            mContent.setBackground(gd);
        }
        mBlurBackgroundHelper.applyPopupBlurBackground(mContent);
    }

    private void animateOpen() {
        if (mIsOpen || mOpenCloseAnimation.getAnimationPlayer().isRunning()) {
            return;
        }
        mIsOpen = true;
        setUpDefaultOpenAnimation().start();
    }

    @Override
    public boolean onControllerInterceptTouchEvent(MotionEvent ev) {
        if (ev.getAction() == MotionEvent.ACTION_DOWN) {
            mNoIntercept = false;
            PrefsFragment fragment =
                    (PrefsFragment) mFragmentManager.findFragmentById(R.id.sheet_prefs);
            RecyclerView list = fragment != null ? fragment.getListView() : null;
            if (list != null && getPopupContainer().isEventOverView(list, ev)
                    && list.canScrollVertically(-1)) {
                mNoIntercept = true;
            }
        }
        return super.onControllerInterceptTouchEvent(ev);
    }

    @Override
    protected void handleClose(boolean animate) {
        handleClose(animate, DEFAULT_CLOSE_DURATION);
    }

    @Override
    protected void onCloseComplete() {
        mBlurBackgroundHelper.releasePopupBlurBackground(mContent);
        super.onCloseComplete();
    }

    @Override
    public void onDetachedFromWindow() {
        Fragment pf = mFragmentManager.findFragmentById(R.id.sheet_prefs);
        if (pf != null && !mFragmentManager.isDestroyed()) {
            try {
                mFragmentManager.beginTransaction()
                        .remove(pf)
                        .commitNowAllowingStateLoss();
            } catch (IllegalStateException ignored) {
                mFragmentManager.beginTransaction()
                        .remove(pf)
                        .commitAllowingStateLoss();
            }
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected boolean isOfType(@FloatingViewType int type) {
        return (type & TYPE_INFO_BOTTOM_SHEET) != 0;
    }

    @Override
    protected Pair<View, String> getAccessibilityTarget() {
        TextView title = findViewById(R.id.title);
        return Pair.create(title, title != null && title.getText() != null
                ? title.getText().toString()
                : getContext().getString(R.string.app_info_title));
    }

    public static class PrefsFragment extends PreferenceFragment
            implements Preference.OnPreferenceChangeListener, Preference.OnPreferenceClickListener {
        private static final String KEY_ICON_PACK = "pref_app_info_icon_pack";
        private static final String KEY_CUSTOM_ICON = "pref_app_info_custom_icon";
        private static final String KEY_SOURCE = "pref_app_info_source";
        private static final String KEY_LAST_UPDATE = "pref_app_info_last_update";
        private static final String KEY_VERSION = "pref_app_info_version";
        private static final String KEY_MORE = "pref_app_info_more";

        private Context mContext;
        private ActivityContext mActivityContext;

        private ItemInfo mItemInfo;
        private ComponentName mComponent;
        private ComponentKey mKey;
        private Rect mSourceBounds;

        @Override
        public void onCreate(Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
            mContext = getActivity();
            mActivityContext = ActivityContext.lookupContext(mContext);
        }

        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            addPreferencesFromResource(R.xml.app_info_preferences);
        }

        @Override
        public RecyclerView onCreateRecyclerView(LayoutInflater inflater, ViewGroup parent,
                                                 Bundle savedInstanceState) {
            RecyclerView view = super.onCreateRecyclerView(inflater, parent, savedInstanceState);
            view.setOverScrollMode(View.OVER_SCROLL_NEVER);
            return view;
        }

        public void loadForApp(ItemInfo itemInfo, Rect sourceBounds) {
            mComponent = itemInfo.getTargetComponent();
            if (mComponent == null) {
                return;
            }
            mItemInfo = itemInfo;
            mKey = new ComponentKey(mComponent, itemInfo.user);
            mSourceBounds = sourceBounds;

            ReloadingListPreference icons = (ReloadingListPreference) findPreference(KEY_ICON_PACK);
            if (icons != null) {
                icons.setValue(IconDatabase.getByComponent(mContext, mKey));
                icons.setOnReloadListener(ctx -> new IconPackPrefSetter(ctx, mComponent));
                icons.setOnPreferenceChangeListener(this);
            }

            Preference customIcon = findPreference(KEY_CUSTOM_ICON);
            if (customIcon != null) {
                boolean hasIconPacks = !IconPackManager.get(mContext).getProviderNames().isEmpty();
                customIcon.setVisible(hasIconPacks);
                customIcon.setOnPreferenceClickListener(pref -> {
                    AbstractFloatingView.closeOpenViews(mActivityContext, false,
                            AbstractFloatingView.TYPE_ICON_PICKER_BOTTOM_SHEET);
                    IconPickerBottomSheet picker = (IconPickerBottomSheet) mActivityContext
                            .getLayoutInflater().inflate(
                                    R.layout.icon_picker_bottom_sheet,
                                    mActivityContext.getDragLayer(),
                                    false);
                    picker.show(mKey, () -> {
                        AppReloader.get(mContext).reload(mKey);
                        if (icons != null) {
                            icons.setValue(IconDatabase.getByComponent(mContext, mKey));
                        }
                    });
                    return true;
                });
            }

            THREAD_POOL_EXECUTOR.execute(() -> {
                MetadataExtractor extractor = new MetadataExtractor(mContext, mComponent);

                CharSequence source = extractor.getSource();
                CharSequence lastUpdate = extractor.getLastUpdate();
                CharSequence version = mContext.getString(
                        R.string.app_info_version_value,
                        extractor.getVersionName(),
                        extractor.getVersionCode());
                Intent marketIntent = extractor.getMarketIntent();

                MAIN_EXECUTOR.execute(() -> {
                    if (!isAdded()) {
                        return;
                    }
                    Preference sourcePref = findPreference(KEY_SOURCE);
                    Preference lastUpdatePref = findPreference(KEY_LAST_UPDATE);
                    Preference versionPref = findPreference(KEY_VERSION);
                    Preference morePref = findPreference(KEY_MORE);

                    sourcePref.setSummary(source);
                    lastUpdatePref.setSummary(lastUpdate);
                    versionPref.setSummary(mComponent.getPackageName() + " " + version);
                    morePref.setOnPreferenceClickListener(this);

                    if (marketIntent != null) {
                        sourcePref.setOnPreferenceClickListener(
                                pref -> tryStartActivity(marketIntent));
                    }
                });
            });
        }

        private boolean tryStartActivity(Intent intent) {
            View view = getView();
            Bundle opts = view != null
                    ? mActivityContext.getActivityLaunchOptions(view, mItemInfo).toBundle()
                    : ActivityOptions.makeBasic().toBundle();
            try {
                mContext.startActivity(intent, opts);
            } catch (Exception ignored) {
            }
            return true;
        }

        @Override
        public boolean onPreferenceChange(Preference preference, Object newValue) {
            if (newValue.equals(IconDatabase.getGlobal(mContext))) {
                IconDatabase.resetForComponent(mContext, mKey);
            } else {
                IconDatabase.setForComponent(mContext, mKey, (String) newValue);
            }
            AppReloader.get(mContext).reload(mKey);
            return true;
        }

        private void onMoreClick() {
            View view = getView();
            Bundle opts = view != null
                    ? mActivityContext.getActivityLaunchOptions(view, mItemInfo).toBundle()
                    : ActivityOptions.makeBasic().toBundle();
            PackageManagerHelper.startDetailsActivityForInfo(
                    mContext, mItemInfo, mSourceBounds, opts);
        }

        @Override
        public boolean onPreferenceClick(Preference preference) {
            onMoreClick();
            return true;
        }
    }
}
