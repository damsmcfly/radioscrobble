/*
 * Copyright (c) 2018-2026. Stephane Treuchot
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights to
 * use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies
 * of the Software, and to permit persons to whom the Software is furnished to
 * do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND,
 * EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES
 * OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
 * NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT
 * HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING
 * FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR
 * OTHER DEALINGS IN THE SOFTWARE.
 */

package com.damsmcfly.radioscrobble.activity;

import android.annotation.SuppressLint;
import android.app.SearchManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.MotionEvent;
import android.widget.ImageButton;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.SystemBarStyle;
import androidx.appcompat.widget.Toolbar;
import androidx.core.view.GravityCompat;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBarDrawerToggle;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;

import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.navigation.NavigationView;
import com.google.android.material.snackbar.Snackbar;
import com.damsmcfly.radioscrobble.BuildConfig;
import com.damsmcfly.radioscrobble.R;
import com.damsmcfly.radioscrobble.adapter.UiUtils;
import com.damsmcfly.radioscrobble.model.Radios;
import com.damsmcfly.radioscrobble.service.NetworkProxy;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class MainActivity extends AppCompatActivity {
  private static final String KEY_REOPEN_SETTINGS = "reopen_settings";
  private boolean isSettingsToReopen = false;
  private static final String LOG_TAG = MainActivity.class.getSimpleName();
  private static final Map<Class<? extends Fragment>, Integer> FRAGMENT_MENU_IDS =
    new HashMap<>() {
      {
        put(MainFragment.class, R.id.action_home);
        put(StationFilterFragment.class, R.id.action_search);
        put(ItemAddFragment.class, R.id.action_add_item);
        put(ModifyFragment.class, R.id.action_modify);
        put(DonationFragment.class, R.id.action_donate);
      }
    };
  // Bottom navigation item -> fragment
  private static final Map<Integer, Class<? extends Fragment>> BOTTOM_NAVIGATION_FRAGMENTS =
    new LinkedHashMap<>() {
      {
        put(R.id.nav_radios, MainFragment.class);
        put(R.id.nav_history, HistoryFragment.class);
        put(R.id.nav_search, StationFilterFragment.class);
      }
    };
  private DrawerLayout drawerLayout;
  private Toolbar toolbar;
  private ActionBarDrawerToggle drawerToggle;
  private FloatingActionButton floatingActionButton;
  private Menu navigationMenu;
  @Nullable
  private AlertDialog loadingAlertDialog;
  private Page aboutPage;
  // Permission request page (replaces the small snackbar)
  private Page permissionPage;
  private TextView permissionMessageTextView;
  @Nullable
  private Runnable permissionAction;
  // Run once when coming back from a system permission screen
  @Nullable
  private Runnable afterPermissionReturn;
  // Pages replacing pop-up dialogs, by id
  private final Map<Integer, Page> pages = new HashMap<>();
  private AppBarLayout appBarLayout;
  private PlayerController playerController;
  private ScrobbleController scrobbleController;
  private SleepController sleepController;
  private AlarmController alarmController;
  private SettingsController settingsController;
  private ImportExportController importExportController;
  private ReportController reportController;
  private Page reportPage;
  private UpnpController upnpController;
  private int navigationMenuCheckedId;
  private NetworkProxy networkProxy;

  @NonNull
  static Bitmap getDefaultIcon(@NonNull Context context, int id) {
    return BitmapFactory.decodeResource(context.getResources(), id);
  }

  @NonNull
  static Bitmap getDefaultIcon(@NonNull Context context) {
    return getDefaultIcon(context, R.drawable.ic_radio_gray);
  }

  @Override
  public boolean onOptionsItemSelected(@NonNull MenuItem item) {
    // Pass the event to ActionBarDrawerToggle, if it returns
    // true, then it has handled the app icon touch event
    if (drawerToggle.onOptionsItemSelected(item)) {
      return true;
    }
    // Back arrow (drawer indicator off): always go back
    if (item.getItemId() == android.R.id.home) {
      goBack();
      return true;
    }
    return super.onOptionsItemSelected(item);
  }

  @Override
  public void onConfigurationChanged(@NonNull Configuration newConfig) {
    super.onConfigurationChanged(newConfig);
    drawerToggle.onConfigurationChanged(newConfig);
  }

  // Is called also when coming back after a "Back" exit
  @Override
  @SuppressLint({"InflateParams", "NonConstantResourceId"})
  protected void onCreate(Bundle savedInstanceState) {
    Log.d(LOG_TAG, "onCreate");
    Radios.setInstance(this, getLoadingAlertDialog());
    super.onCreate(savedInstanceState);
    // Settings
    settingsController = new SettingsController(this);
    final int themeResId = settingsController.getThemeResId();
    setTheme(themeResId);
    // Accent colour choice disabled: the brand red is the only accent
    // getTheme().applyStyle(settingsController.getAccentOverlayResId(), true);
    // System bars are drawn over windowBackground: icons follow the app theme, not the system one
    final SystemBarStyle systemBarStyle = (themeResId == R.style.AppTheme_Light) ?
      SystemBarStyle.light(Color.TRANSPARENT, Color.BLACK) :
      SystemBarStyle.dark(Color.TRANSPARENT);
    EdgeToEdge.enable(this, systemBarStyle, systemBarStyle);
    // Init connexion
    networkProxy = new NetworkProxy(this);
    // Inflate view
    setContentView(R.layout.activity_main);
    drawerLayout = findViewById(R.id.main_activity);
    // Edge-to-edge: the end of the scrolled content must stay above the navigation bar
    final View mainColumn = findViewById(R.id.main_column);
    final View bottomNavigation = findViewById(R.id.bottom_navigation);
    ViewCompat.setOnApplyWindowInsetsListener(drawerLayout, (view, windowInsets) -> {
      final int statusBarHeight = windowInsets.getInsets(WindowInsetsCompat.Type.statusBars()).top;
      mainColumn.setPadding(0, statusBarHeight, 0, 0);
      // Side menu header starts below the status bar
      final View navigationHeader = ((NavigationView) findViewById(R.id.navigation_view)).getHeaderView(0);
      if (navigationHeader != null) {
        navigationHeader.setPadding(navigationHeader.getPaddingLeft(), statusBarHeight,
          navigationHeader.getPaddingRight(), navigationHeader.getPaddingBottom());
      }
      bottomNavigation.setPadding(0, 0, 0, windowInsets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom);
      return windowInsets;
    });
    // ActionBar
    setSupportActionBar(findViewById(R.id.actionbar));
    sleepController = new SleepController(this);
    playerController = new PlayerController(this, findViewById(R.id.player_bar), sleepController);
    scrobbleController = new ScrobbleController(this);
    assert getSupportActionBar() != null;
    getSupportActionBar().setDisplayHomeAsUpEnabled(true);
    // AppBarLayout and Toolbar
    appBarLayout = findViewById(R.id.appbar_layout);
    // Bottom navigation
    for (final Map.Entry<Integer, Class<? extends Fragment>> entry : BOTTOM_NAVIGATION_FRAGMENTS.entrySet()) {
      findViewById(entry.getKey()).setOnClickListener(v -> onBottomNavigationSelected(entry.getValue()));
    }
    // No system back gesture on the arrow: a tap with a slight horizontal slide would be lost
    findViewById(R.id.actionbar).addOnLayoutChangeListener(
      (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
        ViewCompat.setSystemGestureExclusionRects(v, List.of(new Rect(0, 0, v.getHeight(), v.getHeight()))));
    // Alarm
    alarmController = new AlarmController(this);
    // Import/export
    importExportController = new ImportExportController(this);
    reportController = new ReportController(this);
    // Report page: what a report is, then share it
    reportPage = new Page(this, R.string.title_report_page)
      .setView(LayoutInflater.from(this).inflate(R.layout.view_report, null))
      .addAction(R.string.report_share, true, reportController::send);
    // Set navigation drawer toggle (according to documentation)
    drawerToggle = new ActionBarDrawerToggle(this, drawerLayout, R.string.drawer_open, R.string.drawer_close);
    // Set the drawer toggle as the DrawerListener
    drawerLayout.addDrawerListener(drawerToggle);
    // Toolbar arrow / hamburger handled directly (not through the options menu)
    toolbar = findViewById(R.id.actionbar);
    toolbar.setNavigationOnClickListener(v -> onNavigationTap());
    attachNavigationTouch();
    // Navigation drawer
    final NavigationView navigationView = findViewById(R.id.navigation_view);
    navigationView.setNavigationItemSelectedListener(this::onNavigationItemSelected);
    navigationMenu = navigationView.getMenu();
    // About page
    final View aboutView = LayoutInflater.from(this).inflate(R.layout.view_about, null);
    ((TextView) aboutView.findViewById(R.id.version_name_text_view))
      .setText(getString(R.string.version) + BuildConfig.VERSION_NAME);
    // Links
    final String[][] aboutLinks = {
      {Integer.toString(R.id.about_website_button), "https://www.sweeep.fr"},
      {Integer.toString(R.id.about_radioupnp_button), "https://github.com/watea/RadioUpnp"},
      {Integer.toString(R.id.about_scrobblerad_button), "https://github.com/jbwharris/scrobblerad.io"}};
    for (final String[] aboutLink : aboutLinks) {
      aboutView.findViewById(Integer.parseInt(aboutLink[0])).setOnClickListener(v -> {
        try {
          startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(aboutLink[1])));
        } catch (Exception exception) {
          Log.d(LOG_TAG, "About link not opened", exception);
        }
      });
    }
    aboutView.findViewById(R.id.about_update_button).setOnClickListener(v -> UpdateChecker.check(this, true));
    aboutPage = new Page(this, R.string.title_about).setView(aboutView);
    // New version on GitHub?
    UpdateChecker.checkIfDue(this);
    // Permission page
    final View permissionView = LayoutInflater.from(this).inflate(R.layout.view_permission, null);
    permissionMessageTextView = permissionView.findViewById(R.id.permission_message);
    permissionPage = new Page(this, R.string.permission_page_title)
      .setView(permissionView)
      .addAction(R.string.action_not_now, false, () -> afterPermissionReturn = null)
      .addAction(R.string.action_allow, true, () -> {
        if (permissionAction != null) {
          permissionAction.run();
        }
      });
    // UPnP
    upnpController = new UpnpController(this, playerController);
    findViewById(R.id.nav_speakers).setOnClickListener(v -> onBottomNavigationSelected(this::showSpeakers));
    // FAB
    floatingActionButton = findViewById(R.id.floating_action_button);
    // Set fragment if context is not restored by Android
    if (savedInstanceState == null) {
      setFragment(MainFragment.class);
    }
    // Back
    getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
      @Override
      public void handleOnBackPressed() {
        goBack();
      }
    });
    // PlayerController init
    playerController.onActivityCreate();
    // Auto-restart last played radio (fresh start or process kill recovery)
    if (settingsController.isPlayLastRadio() && (Radios.getLastPlayedRadioId(this) != null)) {
      playerController.enableAutoPlay();
    }
    // Intent
    handleIntent(getIntent());
    // Theme changed from Settings: Settings shown straight away, before the
    // restored station list is ever drawn
    if ((savedInstanceState != null) && savedInstanceState.getBoolean(KEY_REOPEN_SETTINGS, false)) {
      settingsController.show();
    }
  }

  @Override
  protected void onNewIntent(@NonNull Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    handleIntent(intent);
  }

  @Override
  protected void onStop() {
    super.onStop();
    // Release UPnP service
    upnpController.onActivityStop();
    // Clear AlarmController call
    alarmController.onActivityStop();
  }

  @Override
  protected void onDestroy() {
    super.onDestroy();
    Log.d(LOG_TAG, "onDestroy");
    // Clear PlayerController call
    playerController.onActivityDestroy();
  }

  @Override
  protected void onStart() {
    super.onStart();
    DonationFragment.consumePendingPurchases(this);
    // Bind to UPnP service
    upnpController.onActivityStart();
    // AlarmController init
    alarmController.onActivityStart();
  }

  @Override
  protected void onPostCreate(Bundle savedInstanceState) {
    super.onPostCreate(savedInstanceState);
    // Sync the toggle state after onRestoreInstanceState has occurred
    drawerToggle.syncState();
  }

  @Override
  protected void onSaveInstanceState(@NonNull Bundle outState) {
    super.onSaveInstanceState(outState);
    outState.putBoolean(KEY_REOPEN_SETTINGS, isSettingsToReopen);
    final Fragment currentFragment = getCurrentFragment();
    // Stored to tag activity has been disposed
    if (currentFragment != null) {
      outState.putString(getString(R.string.key_current_fragment), currentFragment.getClass().getSimpleName());
    }
  }

  // With animation
  void setToolbarExpanded(boolean isExpanded) {
    appBarLayout.setExpanded(isExpanded, true);
  }

  boolean isTileLayout() {
    return settingsController.isTileLayout();
  }

  void onFragmentResume(@NonNull MainActivityFragment mainActivityFragment) {
    invalidateOptionsMenu();
    assert getSupportActionBar() != null;
    getSupportActionBar().setTitle(mainActivityFragment.getTitle());
    updateBottomNavigation(mainActivityFragment);
    floatingActionButton.setOnClickListener(mainActivityFragment.getFloatingActionButtonOnClickListener());
    floatingActionButton.setOnLongClickListener(mainActivityFragment.getFloatingActionButtonOnLongClickListener());
    if (mainActivityFragment.hasFloatingActionButton()) {
      floatingActionButton.show();
    } else {
      floatingActionButton.hide();
    }
    final int resource = mainActivityFragment.getFloatingActionButtonResource();
    if (resource != MainActivityFragment.DEFAULT_RESOURCE) {
      floatingActionButton.setImageResource(resource);
    }
    final Integer menuId = FRAGMENT_MENU_IDS.get(mainActivityFragment.getClass());
    // Change checked menu if necessary
    if (menuId != null) {
      checkNavigationMenu(menuId);
    }
    // Back button?
    final boolean isMainFragment = mainActivityFragment instanceof MainFragment;
    // A-Z index: hidden on screen change; the radio list and search results show it themselves
    findViewById(R.id.section_index_view).setVisibility(View.GONE);
    drawerToggle.setDrawerIndicatorEnabled(isMainFragment);
    toolbar.post(this::attachNavigationTouch);
    drawerLayout.setDrawerLockMode(isMainFragment ? DrawerLayout.LOCK_MODE_UNLOCKED : DrawerLayout.LOCK_MODE_LOCKED_CLOSED);
  }

  void setToolbarTitle(int title) {
    if (getSupportActionBar() != null) {
      getSupportActionBar().setTitle(title);
    }
  }

  // History (bottom navigation, or tap on the player logo)
  void showHistory() {
    onBottomNavigationSelected(HistoryFragment.class);
  }

  // Back to the radio list (bottom navigation "Radios")
  void showRadios() {
    onBottomNavigationSelected(MainFragment.class);
  }

  // Restart (theme change) and come back to Settings
  void recreateKeepingSettings() {
    isSettingsToReopen = true;
    recreate();
  }

  void tell(int message) {
    tell(Snackbar.make(getWindow().getDecorView().getRootView(), message, Snackbar.LENGTH_LONG));
  }

  void tell(@NonNull String message) {
    tell(Snackbar.make(getWindow().getDecorView().getRootView(), message, Snackbar.LENGTH_LONG));
  }

  void tell(@NonNull String message, int action, @NonNull Runnable onAction) {
    tell(Snackbar.make(getWindow().getDecorView().getRootView(), message, Snackbar.LENGTH_LONG)
      .setAction(action, view -> onAction.run()));
  }

  @NonNull
  Fragment setFragment(@NonNull Class<? extends Fragment> fragmentClass) {
    final Fragment currentFragment = getCurrentFragment();
    // Double tap: do not stack the same screen twice
    if (fragmentClass.isInstance(currentFragment)) {
      return currentFragment;
    }
    final Fragment fragment;
    try {
      fragment = fragmentClass.getConstructor().newInstance();
    } catch (Exception exception) {
      // Should not happen
      Log.e(LOG_TAG, "setFragment: internal failure", exception);
      throw new RuntimeException();
    }
    showFragment(fragment);
    return fragment;
  }

  boolean isNowPlayingCardShowing() {
    return (playerController != null) && playerController.getNowPlayingCard().isShowing();
  }

  private void hideNowPlayingCard() {
    if (playerController != null) {
      playerController.getNowPlayingCard().hide();
    }
  }

  private void showFragment(@NonNull Fragment fragment) {
    // Going to another screen closes the card
    hideNowPlayingCard();
    executePendingTransactions();
    final Fragment currentFragment = getCurrentFragment();
    // Same screen already shown: don't stack it twice (would need two back presses)
    if ((currentFragment != null) && (currentFragment.getClass() == fragment.getClass())) {
      if (!(fragment instanceof PageFragment) ||
        (((PageFragment) currentFragment).getPageId() == ((PageFragment) fragment).getPageId())) {
        return;
      }
    }
    final FragmentTransaction fragmentTransaction = getSupportFragmentManager().beginTransaction();
    // Register back if fragment exists
    if (currentFragment != null) {
      fragmentTransaction.addToBackStack(null);
    }
    // Set, and apply now: when coming from the radio list (bottom bar), the list
    // must not get a frame on screen between the two steps
    fragmentTransaction.replace(R.id.content_frame, fragment).commit();
    executePendingTransactions();
  }

  @NonNull
  NetworkProxy getNetworkProxy() {
    assert networkProxy != null;
    return networkProxy;
  }

  @NonNull
  PlayerController getPlayerController() {
    assert playerController != null;
    return playerController;
  }

  @NonNull
  UpnpController getUpnpController() {
    return upnpController;
  }

  // Builds load dialog if necessary
  @NonNull
  AlertDialog getLoadingAlertDialog() {
    return (loadingAlertDialog == null) ?
      loadingAlertDialog = new AlertDialog.Builder(this)
        .setCancelable(false)
        .setView(R.layout.view_loading)
        .create() :
      loadingAlertDialog;
  }

  // onOk launches the system permission request, after the user has read why
  void showPermissionDialog(int message, @NonNull Runnable onOk) {
    showPermissionDialog(message, onOk, null);
  }

  // onReturn runs when the user comes back from the system screen opened by onOk
  void showPermissionDialog(int message, @NonNull Runnable onOk, @Nullable Runnable onReturn) {
    permissionMessageTextView.setText(message);
    permissionAction = () -> {
      afterPermissionReturn = onReturn;
      onOk.run();
    };
    permissionPage.show();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (afterPermissionReturn != null) {
      final Runnable runnable = afterPermissionReturn;
      afterPermissionReturn = null;
      runnable.run();
    }
  }

  // Short message with an action (e.g. Undo)
  void tellWithAction(int message, int action, @NonNull Runnable onAction) {
    final Snackbar snackbar = Snackbar.make(getWindow().getDecorView().getRootView(), message, Snackbar.LENGTH_LONG)
      .setAction(action, view -> onAction.run());
    snackbar.setActionTextColor(UiUtils.getThemeAttributeColor(this, R.attr.appAccent));
    tell(snackbar);
  }

  // Message that stays until acted on or swiped (no pop-up)
  @NonNull
  Snackbar hint(@NonNull String message, int action, @NonNull Runnable onAction) {
    final Snackbar snackbar = Snackbar.make(getWindow().getDecorView().getRootView(), message, Snackbar.LENGTH_INDEFINITE)
      .setAction(action, view -> onAction.run());
    final TextView textView = snackbar.getView().findViewById(com.google.android.material.R.id.snackbar_text);
    if (textView != null) {
      textView.setMaxLines(6);
    }
    snackbar.setActionTextColor(UiUtils.getThemeAttributeColor(this, R.attr.appAccent));
    tell(snackbar);
    return snackbar;
  }

  void runSafelyOnUiThread(@NonNull Runnable runnable) {
    runOnUiThread(() -> {
      if (!isFinishing() && !isDestroyed()) {
        runnable.run();
      }
    });
  }

  void checkNavigationMenu() {
    checkNavigationMenu(navigationMenuCheckedId);
  }

  private void tell(@NonNull Snackbar snackbar) {
    final Context dialogContext = new AlertDialog.Builder(this).getContext();
    snackbar.setTextColor(UiUtils.getThemeAttributeColor(dialogContext, android.R.attr.textColorPrimary)).show();
  }

  // Voice search (empty query matches first radio) or shortcut
  private void handleIntent(@NonNull Intent intent) {
    final String radioName = MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH.equals(intent.getAction()) ?
      intent.getStringExtra(SearchManager.QUERY) :
      intent.getStringExtra(getString(R.string.key_radio_name));
    if (radioName != null) {
      playerController.startReadingFromName(radioName);
    }
  }

  private boolean onNavigationItemSelected(@NonNull MenuItem menuItem) {
    final int id = menuItem.getItemId();
    if (id == R.id.action_alarm) {
      alarmController.launch();
    } else if (id == R.id.action_sleep) {
      sleepController.show();
    } else if (id == R.id.action_export) {
      importExportController.launchExport();
    } else if (id == R.id.action_import) {
      importExportController.launchImport();
    } else if (id == R.id.action_scrobble) {
      scrobbleController.show();
    } else if (id == R.id.action_settings) {
      settingsController.show();
    } else if (id == R.id.action_about) {
      aboutPage.show();
    } else if (id == R.id.action_log) {
      reportPage.show();
    } else {
      // Shall not fail to find!
      for (final Map.Entry<Class<? extends Fragment>, Integer> entry : FRAGMENT_MENU_IDS.entrySet()) {
        if (id == entry.getValue()) {
          setFragment(entry.getKey());
        }
      }
    }
    drawerLayout.closeDrawer(GravityCompat.START);
    // Only fragment destinations stay checked
    return FRAGMENT_MENU_IDS.containsValue(id);
  }

  private void checkNavigationMenu(int id) {
    navigationMenuCheckedId = id;
    // Main destinations are in the bottom navigation, not in the drawer
    final MenuItem menuItem = navigationMenu.findItem(navigationMenuCheckedId);
    if ((menuItem != null) && menuItem.isVisible()) {
      menuItem.setChecked(true);
    }
  }

  // Main destinations: always start from the radio list, so the back stack stays short
  private void onBottomNavigationSelected(@NonNull Class<? extends Fragment> fragmentClass) {
    hideNowPlayingCard();
    final Fragment currentFragment = getCurrentFragment();
    if ((currentFragment != null) && (currentFragment.getClass() == fragmentClass) && !(currentFragment instanceof PageFragment)) {
      return;
    }
    onBottomNavigationSelected(() -> {
      if (fragmentClass != MainFragment.class) {
        setFragment(fragmentClass);
      }
    });
  }

  private void onBottomNavigationSelected(@NonNull Runnable then) {
    backToRadios();
    then.run();
  }

  private void backToRadios() {
    executePendingTransactions();
    final Fragment currentFragment = getCurrentFragment();
    final FragmentManager fragmentManager = getSupportFragmentManager();
    if (!(currentFragment instanceof MainFragment) && !fragmentManager.isStateSaved()) {
      fragmentManager.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE);
    }
  }

  // One press = one screen back. Pending screen changes are applied first,
  // so a quick press never acts on a stale screen.
  // Called directly (arrow, pages), not through the shared back dispatcher:
  // another registered callback could take the event and drop it
  void goBack() {
    // Full now-playing card closes first
    if ((playerController != null) && playerController.getNowPlayingCard().isShowing()) {
      playerController.getNowPlayingCard().hide();
      return;
    }
    final FragmentManager fragmentManager = getSupportFragmentManager();
    executePendingTransactions();
    // The screen may step back internally first
    final Fragment currentFragment = getCurrentFragment();
    if ((currentFragment instanceof MainActivityFragment) && ((MainActivityFragment) currentFragment).onBack()) {
      return;
    }
    if (fragmentManager.getBackStackEntryCount() > 0) {
      if (!fragmentManager.isStateSaved()) {
        fragmentManager.popBackStackImmediate();
      }
    } else {
      finish();
    }
  }

  // Arrow on other screens, drawer on the radio list; decided at tap time
  private void onNavigationTap() {
    executePendingTransactions();
    if (getCurrentFragment() instanceof MainFragment) {
      if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
        drawerLayout.closeDrawer(GravityCompat.START);
      } else {
        drawerLayout.openDrawer(GravityCompat.START);
      }
    } else {
      goBack();
    }
  }

  // The navigation button keeps the whole gesture: parents (drawer edge detection...)
  // may not intercept it, and the action runs on finger up, not on a posted click
  @SuppressLint("ClickableViewAccessibility")
  private void attachNavigationTouch() {
    for (int i = 0; i < toolbar.getChildCount(); i++) {
      final View child = toolbar.getChildAt(i);
      if ((child instanceof ImageButton) &&
        (((ImageButton) child).getDrawable() == toolbar.getNavigationIcon()) &&
        (child.getTag(R.id.actionbar) == null)) {
        child.setTag(R.id.actionbar, Boolean.TRUE);
        child.setOnTouchListener((view, event) -> {
          switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
              view.getParent().requestDisallowInterceptTouchEvent(true);
              view.setPressed(true);
              break;
            case MotionEvent.ACTION_UP:
              view.setPressed(false);
              if ((event.getX() >= 0) && (event.getX() <= view.getWidth()) &&
                (event.getY() >= 0) && (event.getY() <= view.getHeight())) {
                onNavigationTap();
              }
              break;
            case MotionEvent.ACTION_CANCEL:
              view.setPressed(false);
              break;
            default:
          }
          return true;
        });
      }
    }
  }

  // Applies queued fragment transactions; not possible while they are executing
  private void executePendingTransactions() {
    try {
      getSupportFragmentManager().executePendingTransactions();
    } catch (IllegalStateException illegalStateException) {
      Log.d(LOG_TAG, "executePendingTransactions: not now", illegalStateException);
    }
  }

  // UPnP/DLNA speakers (bottom navigation)
  private void showSpeakers() {
    if (networkProxy.isOnLan()) {
      upnpController.showDialog();
    } else {
      tell(R.string.lan_required);
    }
  }

  int registerPage(@NonNull Page page) {
    final int id = pages.size();
    pages.put(id, page);
    return id;
  }

  @Nullable
  Page getPage(int id) {
    return pages.get(id);
  }

  void showPage(@NonNull Page page) {
    final Fragment currentFragment = getCurrentFragment();
    if ((currentFragment instanceof PageFragment) && (((PageFragment) currentFragment).getPage() == page)) {
      return;
    }
    showFragment(PageFragment.newInstance(page.getId()));
  }

  void closePage(@NonNull Page page) {
    final Fragment currentFragment = getCurrentFragment();
    if ((currentFragment instanceof PageFragment) && (((PageFragment) currentFragment).getPage() == page)) {
      goBack();
    }
  }

  private void updateBottomNavigation(@NonNull MainActivityFragment mainActivityFragment) {
    final int selectedId;
    if ((mainActivityFragment instanceof MainFragment) ||
      (mainActivityFragment instanceof ModifyFragment) || (mainActivityFragment instanceof ItemModifyFragment)) {
      selectedId = R.id.nav_radios;
    } else if (mainActivityFragment instanceof HistoryFragment) {
      selectedId = R.id.nav_history;
    } else if ((mainActivityFragment instanceof StationFilterFragment) || (mainActivityFragment instanceof ItemAddFragment)) {
      selectedId = R.id.nav_search;
    } else if ((mainActivityFragment instanceof PageFragment) && (((PageFragment) mainActivityFragment).getPage() != null)) {
      //noinspection DataFlowIssue
      selectedId = ((PageFragment) mainActivityFragment).getPage().bottomNavigationId;
    } else {
      selectedId = View.NO_ID;
    }
    for (final int id : BOTTOM_NAVIGATION_FRAGMENTS.keySet()) {
      findViewById(id).setSelected(id == selectedId);
    }
    findViewById(R.id.nav_speakers).setSelected(R.id.nav_speakers == selectedId);
  }

  @Nullable
  private Fragment getCurrentFragment() {
    return getSupportFragmentManager().findFragmentById(R.id.content_frame);
  }
}