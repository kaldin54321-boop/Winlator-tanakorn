package com.winlator.socialhub;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.compose.ui.platform.ComposeView;
import androidx.fragment.app.Fragment;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import java.util.Arrays;

/**
 * Social Hub entry point hosted from the app main menu. Contains News Feed,
 * Official Videos, Forums and Community Game Configurations.
 *
 * <p>The tab bar is a Compose {@code TabRow} (see {@link SocialHubTabs})
 * synced with the {@link ViewPager2}, so tabs switch by tapping the bar or
 * by swiping left/right. Pages, web content and logic are unchanged.
 */
public class SocialHubFragment extends Fragment {
    public static final int TAB_NEWS = 0;
    public static final int TAB_VIDEOS = 1;
    public static final int TAB_FORUMS = 2;
    public static final int TAB_GAME_CONFIGS = 3;
    private static final int TAB_COUNT = 4;
    private static final String ARG_TAB = "initial_tab";

    public static SocialHubFragment forTab(int tab) {
        SocialHubFragment fragment = new SocialHubFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_TAB, tab);
        fragment.setArguments(args);
        return fragment;
    }

    private Context ctx;
    private int currentTab = TAB_NEWS;
    private ViewPager2 viewPager;

    private final ViewPager2.OnPageChangeCallback pageCallback = new ViewPager2.OnPageChangeCallback() {
        @Override
        public void onPageSelected(int position) {
            currentTab = position;
            SocialHubTabs.setSelectedTab(position);
        }
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        ctx = requireContext();
        AppCompatActivity activity = (AppCompatActivity) requireActivity();
        ActionBar actionBar = activity.getSupportActionBar();
        if (actionBar != null) actionBar.setTitle(ctx.getString(com.winlator.R.string.social_hub));

        View view = inflater.inflate(com.winlator.R.layout.social_hub_fragment, container, false);
        viewPager = view.findViewById(com.winlator.R.id.SocialHubViewPager);
        viewPager.setAdapter(new HubPagerAdapter(this));
        viewPager.registerOnPageChangeCallback(pageCallback);

        if (savedInstanceState != null) currentTab = savedInstanceState.getInt("socialhub_tab", TAB_NEWS);
        else if (getArguments() != null) currentTab = getArguments().getInt(ARG_TAB, TAB_NEWS);

        ComposeView composeTabs = view.findViewById(com.winlator.R.id.ComposeSocialHubTabs);
        SocialHubTabs.setSelectedTab(currentTab);
        if (composeTabs != null) {
            SocialHubTabs.bind(composeTabs,
                Arrays.asList(titleFor(TAB_NEWS), titleFor(TAB_VIDEOS), titleFor(TAB_FORUMS), titleFor(TAB_GAME_CONFIGS)),
                position -> { if (viewPager != null) viewPager.setCurrentItem(position, true); });
        }
        if (currentTab != TAB_NEWS) viewPager.setCurrentItem(currentTab, false);
        return view;
    }

    @Override
    public void onDestroyView() {
        if (viewPager != null) viewPager.unregisterOnPageChangeCallback(pageCallback);
        viewPager = null;
        super.onDestroyView();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("socialhub_tab", currentTab);
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshChildrenOfflineState();
    }

    private String titleFor(int position) {
        if (position == TAB_VIDEOS) return ctx.getString(com.winlator.R.string.socialhub_tab_videos);
        if (position == TAB_FORUMS) return ctx.getString(com.winlator.R.string.socialhub_tab_forums);
        if (position == TAB_GAME_CONFIGS) return ctx.getString(com.winlator.R.string.socialhub_tab_game_configs);
        return ctx.getString(com.winlator.R.string.socialhub_tab_news);
    }

    /** Switches to the given tab with a swipe animation. */
    public void selectTab(int tab) {
        if (tab < 0 || tab >= TAB_COUNT) return;
        currentTab = tab;
        if (viewPager != null) viewPager.setCurrentItem(tab, true);
    }

    private void refreshChildrenOfflineState() {
        for (Fragment f : getChildFragmentManager().getFragments()) {
            if (f instanceof NewsFeedFragment) ((NewsFeedFragment) f).refreshOfflineState();
            else if (f instanceof OfficialVideosFragment) ((OfficialVideosFragment) f).refreshOfflineState();
            else if (f instanceof ForumsFragment) ((ForumsFragment) f).refreshOfflineState();
            else if (f instanceof com.winlator.socialhub.gameconfig.GameConfigsFragment) {
                ((com.winlator.socialhub.gameconfig.GameConfigsFragment) f).refreshOfflineState();
            }
        }
    }

    /** Returns true if a child consumed the back press (article/forum detail). */
    public boolean onBackPressed() {
        // ViewPager2 tags its pages "f" + item id (position here).
        Fragment currentChild = getChildFragmentManager().findFragmentByTag("f" + currentTab);
        if (currentChild instanceof NewsFeedFragment && ((NewsFeedFragment) currentChild).onBackPressed()) return true;
        return currentChild instanceof ForumsFragment && ((ForumsFragment) currentChild).onBackPressed();
    }

    /** Supplies one child fragment per tab; swiping pages through them. */
    private static class HubPagerAdapter extends FragmentStateAdapter {
        HubPagerAdapter(@NonNull Fragment fragment) {
            super(fragment);
        }

        @NonNull
        @Override
        public Fragment createFragment(int position) {
            if (position == TAB_VIDEOS) return new OfficialVideosFragment();
            if (position == TAB_FORUMS) return new ForumsFragment();
            if (position == TAB_GAME_CONFIGS) return new com.winlator.socialhub.gameconfig.GameConfigsFragment();
            return new NewsFeedFragment();
        }

        @Override
        public int getItemCount() {
            return TAB_COUNT;
        }
    }
}
