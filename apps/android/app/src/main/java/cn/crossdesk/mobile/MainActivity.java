package cn.crossdesk.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.UiModeManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.hardware.input.InputManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.*;
import android.text.method.PasswordTransformationMethod;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static cn.crossdesk.mobile.MobileUi.*;

public final class MainActivity extends Activity implements NativeSession.Listener {
    private MobileUi ui;
    private PageHost pageHost;
    private AboutPages aboutPages;
    private AppUpdateChecker appUpdates;
    private AppUpdateInstaller appUpdateInstaller;
    private View settingsUpdateDot, aboutUpdateDot, settingsUpdateButton, aboutUpdateRow, homeProfileTabDot;
    private TextView aboutUpdateLabel;
    private int homeTab = 0; // 0 = 设备, 1 = 连接, 2 = 我的
    private boolean homeDeviceViewCards;
    private String homeSearchQuery = "";
    private String homeFilterMode = "all"; // all | desktop | ssh | online | favorites | ungrouped | group:<name>
    private int connectChannelIndex = 0; // 0=CrossDesk 主机, 1=SSH 直连
    private int connectModeIndex = 0; // 0=远程控制, 1=仅观看, 2=免 SSH 终端
    private boolean terminalOnlySession = false;
    private boolean terminalOnlyDelivered = false;
    private Runnable terminalOnlyProbeTimeout;
    private UuTerminalOverlayView terminalOverlay;
    private static final java.util.concurrent.ExecutorService SFTP_IO =
            java.util.concurrent.Executors.newFixedThreadPool(2);
    private static final int REQUEST_SFTP_UPLOAD = 2901;
    private static final int REQUEST_SFTP_DOWNLOAD = 2902;
    private static final int REQUEST_PEM_IMPORT = 2903;
    private static final int REQUEST_QR_GALLERY = 2904;
    private static final int CAMERA_PERMISSION = 2905;
    private String lastSelfSharedToken = "";
    private String lastDismissedShareToken = "";
    private RemoteShareSupport.Payload clipboardBannerPayload = null;
    private RemoteShareSupport.Payload pendingShareConnect = null;
    private boolean hasPendingTempServerRestore = false;
    private String tempRestoreHost = "api.crossdesk.cn";
    private int tempRestorePort = 9099;
    private LinearLayout clipboardShareBannerView = null;
    private TextView clipboardBannerTitleView = null;
    private TextView clipboardBannerSubView = null;
    private String pendingSftpUploadDir = "";
    private int pendingSftpUploadTabId = 0;
    private Runnable pendingSftpUploadDone = null;
    private java.util.function.BiConsumer<java.io.File, String> pendingSftpUploadStaged = null;
    private java.io.File pendingSftpDownloadFile = null;
    private java.util.function.Consumer<String> pendingPemCallback = null;
    private boolean terminalPickerGuardingSession = false;
    private TextView activeTerminalPill;
    private boolean controlsReturnToDevices;
    private FrameLayout homeTabContainer;
    private boolean homeWideLayout = false;
    private LinearLayout devicesFilterRow;
    private EditText devicesSearchInput, connectPasswordField;
    private MobileUi.Icon devicesViewToggleIcon;
    private LiquidGlass.GlassSwitch connectRememberSwitch;
    private TextView connectErrorText, profileLocalIdText, profileNodeBadge, profileCopyButton;
    private View[] homeTabButtons;
    private MobileUi.Icon[] homeTabIcons;
    private TextView[] homeTabLabels;
    private boolean navigatingBack;
    private FrameLayout canvas, safeArea;
    private View buttonBar;
    // A per-app night override can mask system changes from onConfigurationChanged.
    private final BroadcastReceiver systemAppearance=new BroadcastReceiver() {
        @Override public void onReceive(Context context,Intent intent) { applySystemBars(); }
    };
    private LinearLayout root;
    private EditText remote;
    private boolean connectViewOnly;
    private TextView status, signalBadge, identitySummary;
    private AnnouncementInbox announcementInbox;
    private AnnouncementView announcementView;
    private TextView announcementBadge;
    private View announcementRefresh;
    private String announcementServer="";
    private static final boolean SHOW_WAKE_ON_LAN = false;
    static final String CONTROL_MODE = "controlMode";
    static final String VIRTUAL_MOUSE_STYLE = "virtualMouseStyle";
    static final String PHYSICAL_MOUSE_MODE = "physicalMouseMode";
    static final String GAME_MOUSE_SPEED_PCT = "gameMouseSpeedPct";
    private static final String EDGE_VIDEO = "edgeVideo";
    private static final String AUTO_PICTURE_IN_PICTURE = "autoPictureInPicture";
    private static final String RIGHT_CTRL_AS_WIN = "rightCtrlAsWin", ALT_CAPS_AS_ALT_TAB = "altCapsAsAltTab",
            MOUSE_BACK_AS_RIGHT_CLICK = "mouseBackAsRightClick";
    private SharedPreferences preferences;
    private ThemeMode.Choice themeMode;
    private String settingsDeviceId;
    private boolean recreatingForTheme, skipThemeConsent;
    private RecentConnections history;
    private final RecentConnectionPresence recentPresence=new RecentConnectionPresence();
    private LinearLayout recentGrid;
    private TextView recentCount, recentFilterButton;
    private String recentFilter, recentFilterServer;
    private int recentColumns=2;
    private final Runnable presenceTick=new Runnable(){public void run(){
        if(!recentPresence.isConnected())return;
        recentPresence.maintain(android.os.SystemClock.elapsedRealtime());
        mainHandler.postDelayed(this,1000);
    }};
    private RemotePreviewStore previews;
    private RemotePreviewStore.Capture previewCapture;
    private boolean previewCopying,updatingPreviewSwitch;
    private int previewAttempts;
    private LiquidGlass.GlassSwitch previewSwitch;
    private TextView clearPreviewsButton,previewCleanupError;
    private Dialog previewDialog;
    private Dialog clipboardDialog;
    private final java.util.List<Runnable> previewCards=new java.util.ArrayList<>();
    private final Runnable previewChanged=this::renderPreviews;
    private NativeSession session, signaling;
    private final android.net.ConnectivityManager.NetworkCallback signalingNetwork =
        new android.net.ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(android.net.Network network) {
                runOnUiThread(() -> verifySignaling());
            }
        };
    private void verifySignaling() {
        if ((signaling == null && session == null) || !hasNetworkConsent()) return;
        boolean canResume = foreground && resumed && !isInPictureInPictureMode() &&
                getSystemService(android.net.ConnectivityManager.class).getActiveNetwork() != null;
        if (signaling != null) signaling.verifySignaling(canResume);
        if (session != null && session != signaling) session.verifySignaling(canResume);
    }
    private void markSignalingBackgrounded() {
        if (signaling != null) signaling.markBackgrounded();
        if (session != null && session != signaling) session.markBackgrounded();
    }
    private String signalingServer="", localIdentity="", signalError="";
    private int signalState=-1;
    private boolean foreground, resumed;
    private boolean keyboardCaptureRequested;
    private boolean mouseBackAsRightClick;
    private boolean pictureInPictureUi;
    private boolean enteredPictureInPicture;
    private BackgroundSession backgroundSession;
    private int videoWidth,videoHeight;
    private final RemotePictureInPicture pictureInPicture=new RemotePictureInPicture();
    private RemoteVideoView video;
    private SessionControls controls;
    private UuSessionRootView uuSession;
    private boolean onboardingLandscapeLock;
    private Dialog passwordDialog, progressDialog, privacyDialog;
    private Dialog disconnectDialog;
    private TextView disconnectMessage, lockAction, disconnectAction, cancelDisconnect;
    private Dialog connectionDialog;
    private String pendingConnectionMessage="";
    private Dialog remoteUpdateDialog;
    private Dialog privacyUnlockDialog;
    private Dialog windowsUnlockDialog;
    private TextView privacyUnlockMessage, privacyUnlockConfirm;
    private RemoteVersionCheck remoteVersionCheck;
    private String host, connectedRemote="", connectedHostName="", hostPlatform="", remoteClipboard="", pendingPassword="", page="home";
    private int port,selectedDisplay;
    private JSONArray displays=new JSONArray();
    private static final String MUTED = "remoteAudioMuted";
    private boolean muted;
    private static final String CLIPBOARD_SYNC = "clipboardSync";
    private boolean ready,rememberPassword;
    private boolean remoteServiceAvailable;
    private java.io.File receivedFile;
    private NativeSession documentSession;
    private java.io.File documentToSave;
    // 每次选择使用独立请求号，防止旧会话的迟到结果覆盖当前正在选择的文件。
    private int documentRequest,nextDocumentRequest=1000;
    private final Runnable documentTimeout=()->{if(documentSession!=null&&!foreground)end(L10n.tr("文件选择已超时，会话已结束"));};
    private RemoteVideoSettings videoSettings=new RemoteVideoSettings(1);
    private SharedPreferences sessionDefaults;
    private final android.os.Handler mainHandler=new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable videoSettingsTimeout;
    private RemoteDisplayResolutions displayResolutions=new RemoteDisplayResolutions();
    private Runnable displayResolutionTimeout;
    private String keyboardProfile = "";
    private final java.util.Set<Integer> mappedShortcuts = new java.util.HashSet<>();
    private final java.util.Set<Integer> mappedKeys = new java.util.HashSet<>();

    private String mappingKey(boolean device) {
        return "keyboardMapping/" + hostPlatform + (device ? "/" + serverKey() + "/" + connectedRemote : "");
    }

    private void loadKeyboardMapping() {
        String profile = preferences.getString(mappingKey(true), preferences.getString(mappingKey(false), ""));
        if (profile.equals(keyboardProfile)) return;
        releaseKeys();
        keyboardProfile = profile;
        mappedKeys.clear();
        mappedShortcuts.clear();
        if (profile.isEmpty()) return;
        JSONObject model = KeyboardMappingDialog.model(profile, false, false, "", -1, -1);
        JSONArray keys = model.optJSONArray("typing"), shortcuts = model.optJSONArray("shortcuts");
        if (keys != null) for (int n=0; n<keys.length(); ++n) mappedKeys.add(keys.optInt(n));
        if (shortcuts != null) for (int n=0; n<shortcuts.length(); ++n) mappedShortcuts.add(shortcuts.optInt(n));
    }

    private boolean mappingEnabled() {
        if (keyboardProfile.isEmpty()) return false;
        if (uuSession != null) return !uuSession.isKeymappingActive();
        return controls != null && !controls.gameModeActive();
    }

    private boolean swapMacCtrlCmd() {
        boolean gameActive = uuSession != null ? uuSession.isKeymappingActive()
                : (controls != null && controls.gameModeActive());
        return "macos".equals(hostPlatform) && !gameActive && sessionDefaults != null
                && sessionDefaults.getBoolean(SessionControls.SWAP_MAC_CTRL_CMD_KEY, false);
    }

    private void openKeyboardMappingDialog() {
        if (!ready || session == null || hostPlatform.isEmpty() || "unknown".equals(hostPlatform)) return;
        releaseKeys();
        new KeyboardMappingDialog(this, preferences, mappingKey(false), mappingKey(true),
                "macos".equals(hostPlatform), swapMacCtrlCmd(), () -> {
            loadKeyboardMapping();
            if (uuSession != null) uuSession.onKeyboardMappingChanged();
        }).show();
    }

    private final RemotePhysicalKeyboard physicalKeyboard = new RemotePhysicalKeyboard((code, down) -> {
        if (session != null) session.key(code, down, mappingEnabled() ? keyboardProfile : "",
                swapMacCtrlCmd());
    }, this::sendText);
    private final InputManager.InputDeviceListener inputDevices = new InputManager.InputDeviceListener() {
        @Override public void onInputDeviceAdded(int id) {}
        @Override public void onInputDeviceChanged(int id) { physicalKeyboard.releaseDevice(id); }
        @Override public void onInputDeviceRemoved(int id) {
            physicalKeyboard.releaseDevice(id);
            uuRightBackDevices.remove(id);
            if (video != null) video.inputDeviceRemoved(id);
            if (uuSession != null) uuSession.onInputDeviceRemoved(id);
        }
    };
    private Runnable backAction;

    @Override public void onCreate(Bundle state){
        preferences=getSharedPreferences("settings",MODE_PRIVATE);
        themeMode=LiquidGlass.readThemeChoice(preferences);
        ThemeMode.applyToSystem(this,themeMode);
        LiquidGlass.applyThemeChoice(this,themeMode);
        setTheme(themeMode.isDark(getResources().getConfiguration())?R.style.AppThemeDark:R.style.AppThemeLight);
        super.onCreate(state);
        // Configure edge-to-edge before installing the decor, including on recreation.
        if (Build.VERSION.SDK_INT>=35) getWindow().setDecorFitsSystemWindows(false);
        connectViewOnly = state != null && state.getBoolean("connectViewOnly");
        getSystemService(InputManager.class).registerInputDeviceListener(inputDevices, null);
        getSystemService(android.net.ConnectivityManager.class).registerDefaultNetworkCallback(signalingNetwork);
        ui=new MobileUi(this);history=new RecentConnections(this);
        pageHost=new PageHost(ui);setContentView(pageHost);
        if (Build.VERSION.SDK_INT>=35) {
            // The decor reads the theme's contrast policy during setContentView.
            getWindow().setNavigationBarContrastEnforced(false);
            registerReceiver(systemAppearance,new IntentFilter(Intent.ACTION_CONFIGURATION_CHANGED),RECEIVER_NOT_EXPORTED);
        }
        // Session menus, editors and view-only mode can change within the
        // same window. Observe the activity tree once across reconnections.
        if (Build.VERSION.SDK_INT >= 36 && Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1) {
            pageHost.getViewTreeObserver().addOnGlobalLayoutListener(this::syncKeyboardCapture);
            pageHost.getViewTreeObserver().addOnGlobalFocusChangeListener((old, next) -> syncKeyboardCapture());
        }
        host=preferences.getString("host","api.crossdesk.cn");port=preferences.getInt("port",9099);
        homeDeviceViewCards = preferences.getBoolean("homeDeviceViewCards", false);
        physicalKeyboard.setRightCtrlAsWin(preferences.getBoolean(RIGHT_CTRL_AS_WIN, false));
        physicalKeyboard.setAltCapsAsAltTab(preferences.getBoolean(ALT_CAPS_AS_ALT_TAB, false));
        mouseBackAsRightClick = preferences.getBoolean(MOUSE_BACK_AS_RIGHT_CLICK, false);
        recentPresence.sender=ids->{if(signaling!=null&&!signaling.isClosed())signaling.presenceRequest(ids);};
        recentPresence.changed=this::renderRecentConnections;
        sessionDefaults = preferences;
        remoteVersionCheck=new RemoteVersionCheck(this::showRemoteUpdate);
        appUpdates=new AppUpdateChecker(applicationVersion(),applicationVersionCode(),this::renderAppUpdates);
        appUpdateInstaller=new AppUpdateInstaller(this,this::renderAppUpdates);
        previews=RemotePreviewStore.get(this);previews.addListener(previewChanged);previews.enforceConsent();
        if (getLastNonConfigurationInstance() instanceof AnnouncementInbox inbox
                && state != null && serverKey().equals(state.getString("themeServer"))) {
            announcementInbox=inbox;
            announcementServer=serverKey();
        } else {
            announcementInbox=new AnnouncementInbox(new java.io.File(getNoBackupFilesDir(),"AnnouncementReads"));
        }
        announcementInbox.sender=(request,id)->{if(signaling!=null&&!signaling.isClosed())signaling.announcementRequest(request,id);else announcementInbox.failed(id);};
        announcementInbox.changed=this::renderAnnouncements;
        SshHostEditorDialog.setPemImportRequester(onPemLoaded -> {
            pendingPemCallback = onPemLoaded;
            beginTerminalPickerGuard();
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            try {
                startActivityForResult(intent, REQUEST_PEM_IMPORT);
            } catch (Exception e) {
                endTerminalPickerGuard();
                pendingPemCallback = null;
                toast(L10n.tr("此设备没有可用的文件选择器"));
            }
        });
        restoreThemePage(state);
        handleShareIntent(getIntent());
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShareIntent(intent);
    }
    // Keep the in-memory catalog across a theme change, including paged and offline items.
    // close() detaches the old activity's callbacks before the new one binds them.
    @Override public Object onRetainNonConfigurationInstance() {
        return recreatingForTheme ? announcementInbox : null;
    }
    private void restoreThemePage(Bundle state) {
        if (state == null || !state.containsKey("themePage")) { home(""); return; }
        skipThemeConsent=state.getBoolean("skipThemeConsent");
        updateHomeOrientation();
        homeTab = state.getInt("homeTab", 0);
        homeFilterMode = state.getString("homeFilterMode", "all");
        homeSearchQuery = state.getString("homeSearchQuery", "");
        recentFilter=state.getString("themeRecentFilter");
        recentFilterServer=state.getString("themeServer");
        String savedPage=state.getString("themePage", "home");
        switch (savedPage) {
            case "controls-settings" -> controlsSettingsPage(null, false);
            case "network-settings" -> networkSettingsPage();
            case "privacy-security" -> privacySecurityPage();
            case "settings" -> { homeTab = 2; home(""); }
            case "device-settings" -> {
                JSONObject device=serverKey().equals(state.getString("themeServer"))
                        ? history.find(serverKey(),state.getString("themeDevice","")) : null;
                if (device!=null) controlsSettingsPage(device, controlsReturnToDevices);
                else { homeTab = 2; home(""); }
            }
            case "privacy" -> privacyPage();
            case "privacy-policy" -> privacyPolicyPage();
            case "announcements" -> announcements();
            case "announcement-detail" -> {
                AnnouncementInbox.Item item=announcementInbox.find(state.getLong("themeAnnouncement"),
                        state.getLong("themeRevision"));
                if (item!=null) announcementDetail(item);
                else announcements();
            }
            case "home", "session" -> {
                home(state.getString("themeConnectionMessage", ""));
                if (state.containsKey("themeRemoteInput") && remote != null) remote.setText(state.getString("themeRemoteInput"));
            }
            default -> aboutPages().restore(savedPage);
        }
    }
    private boolean themeChanged() {
        return themeMode.isDark(getResources().getConfiguration())!=ui.dark;
    }
    private void recreateForTheme() {
        if (recreatingForTheme || isFinishing()) return;
        recreatingForTheme=true;
        pageHost.finish();
        skipThemeConsent=foreground&&(privacyDialog==null||!privacyDialog.isShowing());
        recreate();
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("connectViewOnly", connectViewOnly);
        state.putInt("homeTab", homeTab);
        state.putString("homeFilterMode", homeFilterMode);
        state.putString("homeSearchQuery", homeSearchQuery);
        if (!recreatingForTheme) return;
        state.putString("themePage",page);
        state.putString("themeServer",serverKey());
        state.putString("themeRecentFilter",recentFilter);
        if ("device-settings".equals(page)) state.putString("themeDevice",settingsDeviceId);
        if ("announcement-detail".equals(page)) {
            state.putLong("themeAnnouncement",announcementView.id);
            state.putLong("themeRevision",announcementView.revision);
        }
        state.putBoolean("skipThemeConsent",skipThemeConsent);
        state.putString("themeConnectionMessage",pendingConnectionMessage);
        if ("home".equals(page) && remote!=null) state.putString("themeRemoteInput",remote.getText().toString());
    }
    private int dp(float value){return ui.dp(value);}
    private LinearLayout column(){return ui.column();}
    private LinearLayout row(){return ui.row();}
    private TextView text(String title,int size,boolean bold){return ui.text(title,size,bold);}
    private String serverKey(){return host+":"+port;}
    private void toast(String value){Toast.makeText(this,value,Toast.LENGTH_SHORT).show();}
    private void hideKeyboard(){((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(root.getWindowToken(),0);root.clearFocus();}
    // Legacy inset handling also includes the IME on non-session pages. The
    // per-page decor-fitting call below is restricted to Android 11–14.
    @SuppressWarnings("deprecation")
    private void installRoot(String nextPage,boolean sessionPage){
        PageHost.Motion motion=PageHost.Motion.NONE;
        if(canvas!=null&&foreground&&!page.equals(nextPage)){
            if(nextPage.equals("session"))motion=PageHost.Motion.SESSION_IN;
            else if(page.equals("session"))motion=PageHost.Motion.SESSION_OUT;
            else motion=navigatingBack||nextPage.equals("home")?PageHost.Motion.POP:PageHost.Motion.PUSH;
        }
        if(root!=null)hideKeyboard();
        boolean leavingAbout = page.equals("about") && !nextPage.equals("about");
        page=nextPage;
        if(leavingAbout)appUpdateInstaller.stop();
        syncKeyboardCapture();
        // Enforce edge-to-edge on Android 11–14 to match Android 15+, so aurora
        // fills behind system bars & display cutouts while safeArea insets content.
        if(Build.VERSION.SDK_INT>=30&&Build.VERSION.SDK_INT<35)getWindow().setDecorFitsSystemWindows(false);
        @SuppressWarnings("deprecation")
        int desiredSoftMode = sessionPage
                ? WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
                : WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        if ((getWindow().getAttributes().softInputMode & WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST) != desiredSoftMode) {
            getWindow().setSoftInputMode(desiredSoftMode);
        }
        boolean edge = sessionPage && Build.VERSION.SDK_INT >= 30 && preferences.getBoolean(EDGE_VIDEO, false);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowManager.LayoutParams params = getWindow().getAttributes();
            int mode = edge ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                            : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
            if (params.layoutInDisplayCutoutMode != mode) {
                params.layoutInDisplayCutoutMode = mode;
                getWindow().setAttributes(params);
            }
        }
        signalBadge=null;identitySummary=null;announcementBadge=null;announcementView=null;announcementRefresh=null;
        settingsUpdateDot=null;aboutUpdateDot=null;settingsUpdateButton=null;aboutUpdateRow=null;aboutUpdateLabel=null;homeProfileTabDot=null;
        homeTabContainer=null;devicesFilterRow=null;devicesSearchInput=null;devicesViewToggleIcon=null;
        connectPasswordField=null;connectRememberSwitch=null;connectErrorText=null;
        profileLocalIdText=null;profileNodeBadge=null;profileCopyButton=null;
        homeTabButtons=null;homeTabIcons=null;homeTabLabels=null;remote=null;
        previewSwitch=null;clearPreviewsButton=null;previewCleanupError=null;previewCards.clear();recentGrid=null;
        canvas=new FrameLayout(this);
        if (sessionPage) {
            canvas.setBackgroundColor(Color.BLACK);
        } else {
            LiquidGlass.AuroraPreset preset = "home".equals(nextPage)
                    ? LiquidGlass.AuroraPreset.BRAND_BLUE
                    : LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO;
            canvas.setBackground(LiquidGlass.auroraPage(preset));
        }
        safeArea=new FrameLayout(this);canvas.addView(safeArea,new FrameLayout.LayoutParams(-1,-1));
        root=ui.pageColumn(sessionPage?0:nextPage.equals("home")?1200:720);
        safeArea.addView(root,new FrameLayout.LayoutParams(-1,-1,Gravity.TOP|Gravity.CENTER_HORIZONTAL));
        buttonBar=null;
        if (Build.VERSION.SDK_INT>=35 && !sessionPage) {
            buttonBar=new View(this);
            canvas.addView(buttonBar,new FrameLayout.LayoutParams(0,0));
        }
        safeArea.setOnApplyWindowInsetsListener((view,insets)->{
            if (view==safeArea) layoutButtonBar(insets);
            if(sessionPage&&(pictureInPictureUi||isInPictureInPictureMode())){view.setPadding(0,0,0,0);return insets;}
            boolean isLand=getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE;
            if(Build.VERSION.SDK_INT>=30){
                int barTypes = WindowInsets.Type.systemBars();
                android.graphics.Insets bars=insets.getInsets(barTypes|WindowInsets.Type.displayCutout());
                int padL=bars.left,padT=bars.top,padR=bars.right,padB=bars.bottom;
                if(isLand&&Build.VERSION.SDK_INT>=31){
                    android.view.RoundedCorner tl=insets.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_LEFT);
                    android.view.RoundedCorner bl=insets.getRoundedCorner(android.view.RoundedCorner.POSITION_BOTTOM_LEFT);
                    android.view.RoundedCorner tr=insets.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_RIGHT);
                    android.view.RoundedCorner br=insets.getRoundedCorner(android.view.RoundedCorner.POSITION_BOTTOM_RIGHT);
                    int rL=Math.max(tl!=null?tl.getRadius():0,bl!=null?bl.getRadius():0);
                    int rR=Math.max(tr!=null?tr.getRadius():0,br!=null?br.getRadius():0);
                    padL=Math.max(padL,Math.round(rL*0.48f));
                    padR=Math.max(padR,Math.round(rR*0.48f));
                }
                if(sessionPage){
                    if(uuSession!=null){
                        // In full-screen immersive sessions, pulling up the soft keyboard
                        // transiently reveals the system status/navigation bars. Feed only
                        // stable physical cutout/corner insets to the session viewport so
                        // transient navbar appearance never relocates or jitters the screen.
                        android.graphics.Insets stableBars = isInMultiWindowMode()
                                ? bars
                                : insets.getInsets(WindowInsets.Type.displayCutout());
                        int sL = stableBars.left, sT = stableBars.top, sR = stableBars.right, sB = stableBars.bottom;
                        if (isLand && Build.VERSION.SDK_INT >= 31) {
                            android.view.RoundedCorner tl = insets.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_LEFT);
                            android.view.RoundedCorner bl = insets.getRoundedCorner(android.view.RoundedCorner.POSITION_BOTTOM_LEFT);
                            android.view.RoundedCorner tr = insets.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_RIGHT);
                            android.view.RoundedCorner br = insets.getRoundedCorner(android.view.RoundedCorner.POSITION_BOTTOM_RIGHT);
                            int rL = Math.max(tl != null ? tl.getRadius() : 0, bl != null ? bl.getRadius() : 0);
                            int rR = Math.max(tr != null ? tr.getRadius() : 0, br != null ? br.getRadius() : 0);
                            sL = Math.max(sL, Math.round(rL * 0.48f));
                            sR = Math.max(sR, Math.round(rR * 0.48f));
                        }
                        view.setPadding(0, 0, 0, 0);
                        uuSession.onSystemSafeInsets(sL, sT, sR, sB);
                    }else{
                        boolean extend = edge && !isInMultiWindowMode();
                        android.graphics.Insets pad = extend ? insets.getInsets(barTypes) : bars;
                        view.setPadding(pad.left, pad.top, pad.right, pad.bottom);
                        if (view == safeArea && controls != null && edge) {
                            controls.setCutouts(extend ? insets.getDisplayCutout() : null, bars, pad);
                        }
                    }
                    updateSessionKeyboardInsets(view,insets,padB);
                }else{
                    android.graphics.Insets ime=insets.getInsets(WindowInsets.Type.ime());
                    view.setPadding(padL,padT,padR,Math.max(padB,ime.bottom));
                }
            }else{
                int l=insets.getSystemWindowInsetLeft();
                int t=insets.getSystemWindowInsetTop();
                int r=insets.getSystemWindowInsetRight();
                int b=insets.getSystemWindowInsetBottom();
                int cL = 0, cT = 0, cR = 0, cB = 0;
                if(Build.VERSION.SDK_INT>=28){
                    android.view.DisplayCutout cutout=insets.getDisplayCutout();
                    if(cutout!=null){
                        cL=cutout.getSafeInsetLeft();
                        cT=cutout.getSafeInsetTop();
                        cR=cutout.getSafeInsetRight();
                        cB=cutout.getSafeInsetBottom();
                        l=Math.max(l,cL);
                        t=Math.max(t,cT);
                        r=Math.max(r,cR);
                        b=Math.max(b,cB);
                    }
                }
                if(sessionPage&&uuSession!=null){
                    view.setPadding(0,0,0,0);
                    if (isInMultiWindowMode()) {
                        uuSession.onSystemSafeInsets(l,t,r,b);
                    } else {
                        uuSession.onSystemSafeInsets(cL,cT,cR,cB);
                    }
                }else{
                    if(sessionPage&&isLand){
                        int minSide=dp(12);
                        l=Math.max(l,minSide);
                        r=Math.max(r,minSide);
                    }
                    view.setPadding(l,t,r,b);
                }
            }
            return insets;
        });
        if(sessionPage)observeSessionImeAnimation(safeArea);
        root.setFocusableInTouchMode(true);pageHost.show(canvas,motion);
        applySystemBars();
    }
    // Some Android 15 taskbars tint the three buttons with the system palette even
    // when the app requests another appearance. Leave gesture insets transparent.
    private void layoutButtonBar(WindowInsets insets) {
        if (Build.VERSION.SDK_INT<35 || buttonBar==null) return;
        android.graphics.Insets buttons=android.graphics.Insets.min(
                insets.getInsets(WindowInsets.Type.navigationBars()),
                insets.getInsets(WindowInsets.Type.tappableElement()));
        int side=Math.max(buttons.left,buttons.right);
        int width=side>0?side:FrameLayout.LayoutParams.MATCH_PARENT;
        int height=side>0?FrameLayout.LayoutParams.MATCH_PARENT:buttons.bottom;
        int gravity=side==0?Gravity.BOTTOM:buttons.left>0?Gravity.LEFT:Gravity.RIGHT;
        FrameLayout.LayoutParams params=(FrameLayout.LayoutParams)buttonBar.getLayoutParams();
        if (params.width==width && params.height==height && params.gravity==gravity) return;
        buttonBar.setLayoutParams(new FrameLayout.LayoutParams(width,height,gravity));
        applySystemBars();
    }

    private void updateSessionKeyboardInsets(View view,WindowInsets insets,int navigationBottom){
        if(android.os.Build.VERSION.SDK_INT<30||view!=safeArea||(controls==null&&uuSession==null)||pictureInPictureUi||isInPictureInPictureMode())return;
        int ime=WindowInsets.Type.ime();
        int rawImeBottom = Math.max(0, insets.getInsets(ime).bottom);
        boolean imeVis=insets.isVisible(ime);
        if(controls!=null){
            int legacyImeHeight=Math.max(0,rawImeBottom-navigationBottom);
            controls.keyboardInsets(legacyImeHeight,imeVis,navigationBottom);
        }
        // uuSession renders full-bleed (safeArea padding = 0), so IME height must be
        // measured directly from the screen bottom without subtracting the transient navbar.
        if(uuSession!=null)uuSession.onSystemImeInsets(rawImeBottom,imeVis);
    }
    private void observeSessionImeAnimation(View view){
        if(android.os.Build.VERSION.SDK_INT<30)return;
        view.setWindowInsetsAnimationCallback(new WindowInsetsAnimation.Callback(WindowInsetsAnimation.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE){
            @Override public void onPrepare(WindowInsetsAnimation animation){
                if((animation.getTypeMask()&WindowInsets.Type.ime())!=0&&view==safeArea&&uuSession!=null
                        &&!pictureInPictureUi&&!isInPictureInPictureMode()){
                    uuSession.setImeAnimating(true);
                }
            }
            @Override public WindowInsets onProgress(WindowInsets insets,List<WindowInsetsAnimation> running){
                if(view==safeArea&&uuSession!=null&&!pictureInPictureUi&&!isInPictureInPictureMode()){
                    for(WindowInsetsAnimation anim:running){
                        if((anim.getTypeMask()&WindowInsets.Type.ime())!=0){
                            uuSession.onSystemImeAnimationProgress(insets.getInsets(WindowInsets.Type.ime()).bottom);
                            break;
                        }
                    }
                }
                return insets;
            }
            @Override public void onEnd(WindowInsetsAnimation animation){
                if((animation.getTypeMask()&WindowInsets.Type.ime())==0||view!=safeArea||
                        (controls==null&&uuSession==null)||pictureInPictureUi||isInPictureInPictureMode())return;
                if(uuSession!=null)uuSession.setImeAnimating(false);
                // Pick up a missed child dispatch now and refresh the root's cached insets next layout.
                view.requestApplyInsets();
                WindowInsets insets=view.getRootWindowInsets();
                if(insets!=null)updateSessionKeyboardInsets(view,insets,insets.getInsets(
                        WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()).bottom);
            }
        });
    }
    // Android 8–10 require system UI flags instead of WindowInsetsController.
    @SuppressWarnings("deprecation")
    private void applySystemBars() {
        boolean sessionPage = "session".equals(page);
        boolean immersive = sessionPage && !isInMultiWindowMode();
        boolean lightBars = !sessionPage && LiquidGlass.isLightTheme();
        getWindow().getDecorView().setBackgroundColor(sessionPage ? Color.BLACK : LiquidGlass.CANVAS_BASE);
        if (video != null) {
            video.setImmersiveSession(immersive && !isInPictureInPictureMode());
        }
        if (uuSession != null) {
            uuSession.setSessionGestureExclusion(immersive && !isInPictureInPictureMode());
        }
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller == null) return;
            int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            boolean lightNavigation = lightBars;
            if (buttonBar != null && buttonBar.getLayoutParams().height != 0) {
                lightNavigation = switch (getSystemService(UiModeManager.class).getNightMode()) {
                    case UiModeManager.MODE_NIGHT_YES -> false;
                    case UiModeManager.MODE_NIGHT_NO -> true;
                    default -> lightBars;
                };
                buttonBar.setBackgroundColor(getColor(lightNavigation ? R.color.app_background_light : R.color.app_background_dark));
            }
            int appearance = (lightBars ? WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS : 0)
                    | (lightNavigation ? WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS : 0);
            controller.setSystemBarsAppearance(appearance, light);
            int bars = WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars();
            if (immersive) {
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(bars);
            } else {
                controller.show(bars);
            }
        } else {
            int flags = 0;
            if (immersive) flags |= View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION;
            else if (lightBars) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (android.os.Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }
    }
    private EditText field(String hint,int type){
        EditText v=new EditText(this);v.setHint(hint);v.setContentDescription(hint);v.setInputType(type);v.setSingleLine(true);v.setTextSize(15);v.setTextColor(ui.ink);v.setHintTextColor(ui.mutedIcon);
        v.setPadding(dp(14),0,dp(14),0);v.setBackground(LiquidGlass.inputFieldDrawable(this,LiquidGlass.R_MD,false));v.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);return v;
    }
    private LinearLayout navigation(String title,Runnable back){
        LinearLayout bar=row();bar.setPadding(dp(12),0,dp(12),0);root.addView(bar,ui.size(-1,56));
        bar.addView(ui.iconButton("back",L10n.tr("返回"),this::navigateBack),ui.size(44,44));
        TextView label=text(title,17,true);label.setGravity(Gravity.CENTER);label.setSingleLine();label.setEllipsize(TextUtils.TruncateAt.END);bar.addView(label,new LinearLayout.LayoutParams(0,-1,1));
        bar.addView(new View(this),ui.size(44,44));backAction=back;return bar;
    }
    LinearLayout formPage(String name,String title,Runnable back){
        installRoot(name,false);navigation(title,back);ScrollView scroll=new ScrollView(this);scroll.setId(R.id.page_scroll);scroll.setFillViewport(true);scroll.setVerticalScrollBarEnabled(false);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout content=column();content.setPadding(dp(20),dp(16),dp(20),dp(28));scroll.addView(content);return content;
    }
    LinearLayout section(LinearLayout content,String title){
        return section(content,title,12);
    }
    private LinearLayout section(LinearLayout content,String title,int radius){
        return section(content,title,radius,null);
    }
    private LinearLayout section(LinearLayout content,String title,int radius,String help){
        if(!title.isEmpty()){
            TextView label=text(title,13,false);label.setTextColor(ui.secondary);label.setPadding(dp(16),dp(12),0,dp(8));
            if(help!=null)label.setTooltipText(help);
            content.addView(label);
        }
        LinearLayout card=column();ui.card(card,radius);content.addView(card);return card;
    }
    void footer(LinearLayout content,String title){TextView v=text(title,12,false);v.setTextColor(ui.secondary);v.setLineSpacing(dp(3),1);v.setPadding(dp(16),dp(8),dp(16),dp(16));content.addView(v);}
    LinearLayout link(LinearLayout parent,String title,String detail,Runnable action){
        LinearLayout item=linkRow(parent,title,detail);
        item.setOnClickListener(v->action.run());
        return item;
    }
    private LinearLayout linkRow(LinearLayout parent,String title,String detail){
        LinearLayout item=row();item.setPadding(dp(16),dp(14),dp(12),dp(14));item.setMinimumHeight(dp(48));
        item.addView(text(title,16,false),new LinearLayout.LayoutParams(0,-2,1));TextView value=text(detail,15,false);value.setTextColor(ui.secondary);item.addView(value);
        TextView chevron=text(" ›",22,false);chevron.setTextColor(ui.mutedIcon);item.addView(chevron);item.setContentDescription(title+(detail.isEmpty()?"":"，"+detail));item.setClickable(true);item.setFocusable(true);parent.addView(item);
        return item;
    }
    private boolean isTablet(){
        boolean tablet=getResources().getConfiguration().smallestScreenWidthDp>=600;
        if(android.os.Build.VERSION.SDK_INT>=30){
            android.graphics.Rect bounds=getWindowManager().getMaximumWindowMetrics().getBounds();
            tablet|=Math.min(bounds.width(),bounds.height())>=dp(600);
        }
        return tablet;
    }
    @android.annotation.SuppressLint("SourceLockedOrientationActivity") // Phones keep the portrait home; tablets and multi-window follow user rotation settings.
    private void updateHomeOrientation(){
        int orientation=isTablet()||isInMultiWindowMode()?ActivityInfo.SCREEN_ORIENTATION_FULL_USER:ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
        if(getRequestedOrientation()!=orientation)setRequestedOrientation(orientation);
    }
    private void openHomeTab(int tab) {
        homeTab = tab;
        home("");
    }

    private boolean shouldUseWideHomeLayout(Configuration config) {
        // Phones lock home to portrait; never pick the tablet sidebar while a landscape
        // remote session is still asynchronously rotating back to portrait.
        if (!isTablet() && !isInMultiWindowMode()) return false;
        Configuration effective = config != null ? config : getResources().getConfiguration();
        return effective.screenWidthDp >= 820;
    }

    private void home(String message){
        backAction = (homeTab == 0) ? null : () -> selectHomeTab(0);
        updateHomeOrientation();
        installRoot("home", false);
        if (!serverKey().equals(recentFilterServer)) {
            homeFilterMode = "all";
            recentFilter = null;
            recentFilterServer = serverKey();
        }

        boolean wide = shouldUseWideHomeLayout(getResources().getConfiguration());
        homeWideLayout = wide;
        String[] tabTitles = {L10n.tr("设备"), L10n.tr("连接"), L10n.tr("我的")};
        String[] tabIconNames = {"display", "bolt", "user"};
        homeTabButtons = new View[3];
        homeTabIcons = new MobileUi.Icon[3];
        homeTabLabels = new TextView[3];

        if (wide) {
            LinearLayout shell = new LinearLayout(this);
            shell.setOrientation(LinearLayout.HORIZONTAL);
            root.addView(shell, new LinearLayout.LayoutParams(-1, 0, 1));

            LinearLayout sidebar = column();
            sidebar.setBackgroundColor(LiquidGlass.isLightTheme() ? 0xA6FFFFFF : 0xC20B1524);
            sidebar.setPadding(dp(12), dp(20), dp(12), dp(18));

            LinearLayout brand = row();
            brand.setPadding(dp(6), 0, dp(6), dp(20));
            FrameLayout logo = new FrameLayout(this);
            logo.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{LiquidGlass.ACCENT_BLUE, LiquidGlass.ACCENT_BLUE_DEEP}));
            ((GradientDrawable) logo.getBackground()).setCornerRadius(dp(9));
            logo.addView(ui.icon("display", Color.WHITE), new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
            brand.addView(logo, ui.size(32, 32));
            TextView appTitle = text("CrossDesk", 17, true);
            appTitle.setPadding(dp(10), 0, 0, 0);
            brand.addView(appTitle);
            sidebar.addView(brand);

            for (int i = 0; i < 3; i++) {
                final int idx = i;
                LinearLayout item = row();
                item.setPadding(dp(12), dp(10), dp(12), dp(10));
                item.setClickable(true);
                item.setFocusable(true);
                LiquidGlass.attachPressFeedback(item, false);
                MobileUi.Icon ic = ui.icon(tabIconNames[i], ui.secondary);
                item.addView(ic, ui.size(20, 20));
                TextView lbl = text(tabTitles[i], 15, false);
                lbl.setPadding(dp(12), 0, 0, 0);
                item.addView(lbl, new LinearLayout.LayoutParams(0, -2, 1));
                if (i == 2) {
                    homeProfileTabDot = updateDot();
                    item.addView(homeProfileTabDot, ui.size(8, 8));
                }
                item.setOnClickListener(v -> selectHomeTab(idx));
                LinearLayout.LayoutParams lp = ui.size(-1, 44);
                lp.bottomMargin = dp(6);
                sidebar.addView(item, lp);
                homeTabButtons[i] = item;
                homeTabIcons[i] = ic;
                homeTabLabels[i] = lbl;
            }
            sidebar.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1));
            activeTerminalPill = buildActiveTerminalPill();
            LinearLayout.LayoutParams sideTermLp = ui.size(-1, 38);
            sideTermLp.topMargin = dp(8);
            sidebar.addView(activeTerminalPill, sideTermLp);
            shell.addView(sidebar, new LinearLayout.LayoutParams(dp(212), -1));

            View sep = new View(this);
            sep.setBackgroundColor(LiquidGlass.HAIRLINE);
            shell.addView(sep, new LinearLayout.LayoutParams(Math.max(1, dp(0.75f)), -1));

            homeTabContainer = new FrameLayout(this);
            FrameLayout tabletDetailWrap = new FrameLayout(this);
            tabletDetailWrap.addView(homeTabContainer, new FrameLayout.LayoutParams(-1, -1));
            clipboardShareBannerView = buildClipboardShareBanner();
            int wideScreenW = dp(getResources().getConfiguration().screenWidthDp);
            FrameLayout.LayoutParams bannerLp = new FrameLayout.LayoutParams(
                    Math.min(Math.max(dp(260), wideScreenW - dp(260)), dp(520)),
                    -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            bannerLp.bottomMargin = dp(20);
            tabletDetailWrap.addView(clipboardShareBannerView, bannerLp);
            shell.addView(tabletDetailWrap, new LinearLayout.LayoutParams(0, -1, 1));
        } else {
            FrameLayout shell = new FrameLayout(this);
            shell.setClipChildren(false);
            root.addView(shell, new LinearLayout.LayoutParams(-1, 0, 1));

            homeTabContainer = new FrameLayout(this);
            shell.addView(homeTabContainer, new FrameLayout.LayoutParams(-1, -1));

            clipboardShareBannerView = buildClipboardShareBanner();
            FrameLayout.LayoutParams bannerLp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            bannerLp.setMargins(dp(16), 0, dp(16), dp(84));
            shell.addView(clipboardShareBannerView, bannerLp);

            // Floating Active Terminal Resume Pill visible across ALL 3 Home tabs
            activeTerminalPill = buildActiveTerminalPill();
            activeTerminalPill.setElevation(dp(14));
            FrameLayout.LayoutParams floatTermLp = new FrameLayout.LayoutParams(-2, dp(38), Gravity.BOTTOM | Gravity.END);
            floatTermLp.setMarginEnd(dp(18));
            floatTermLp.bottomMargin = dp(82);
            shell.addView(activeTerminalPill, floatTermLp);

            // Floating 3-Tab Liquid Glass Pill Dock
            LinearLayout dock = row();
            dock.setPadding(dp(6), dp(5), dp(6), dp(5));
            GradientDrawable dockBg = new GradientDrawable();
            dockBg.setShape(GradientDrawable.RECTANGLE);
            dockBg.setCornerRadius(dp(999));
            dockBg.setColor(LiquidGlass.isLightTheme() ? 0xD9FFFFFF : 0xCC0A1424);
            dockBg.setStroke(Math.max(1, dp(0.75f)), LiquidGlass.isLightTheme() ? 0x260C2440 : 0x38BAE6FD);
            dock.setBackground(dockBg);
            dock.setElevation(dp(12));
            dock.setClipToOutline(true);

            for (int i = 0; i < 3; i++) {
                final int idx = i;
                FrameLayout cellWrap = new FrameLayout(this);
                cellWrap.setClipChildren(false);
                LinearLayout cell = column();
                cell.setGravity(Gravity.CENTER);
                cell.setPadding(dp(4), dp(4), dp(4), dp(4));
                FrameLayout iconWrap = new FrameLayout(this);
                iconWrap.setClipChildren(false);
                MobileUi.Icon ic = ui.icon(tabIconNames[i], ui.secondary);
                iconWrap.addView(ic, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
                if (i == 2) {
                    homeProfileTabDot = updateDot();
                    FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(dp(7), dp(7), Gravity.TOP | Gravity.END);
                    dotLp.topMargin = -dp(1);
                    dotLp.setMarginEnd(-dp(5));
                    iconWrap.addView(homeProfileTabDot, dotLp);
                }
                cell.addView(iconWrap, ui.size(28, 22));
                TextView lbl = text(tabTitles[i], 11, false);
                lbl.setGravity(Gravity.CENTER);
                lbl.setPadding(0, dp(2), 0, 0);
                cell.addView(lbl);
                cellWrap.addView(cell, new FrameLayout.LayoutParams(-1, -1));
                cellWrap.setClickable(true);
                cellWrap.setFocusable(true);
                cellWrap.setContentDescription(tabTitles[i]);
                LiquidGlass.attachPressFeedback(cellWrap, false);
                cellWrap.setOnClickListener(v -> selectHomeTab(idx));
                dock.addView(cellWrap, new LinearLayout.LayoutParams(0, dp(50), 1));
                homeTabButtons[i] = cellWrap;
                homeTabIcons[i] = ic;
                homeTabLabels[i] = lbl;
            }
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            int phoneAvailW = (!isTablet() && !isInMultiWindowMode())
                    ? Math.min(dm.widthPixels, dm.heightPixels) : dm.widthPixels;
            int maxDockW = Math.min(Math.max(dp(240), phoneAvailW - dp(40)), dp(360));
            FrameLayout.LayoutParams dockLp = new FrameLayout.LayoutParams(maxDockW, dp(60), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            dockLp.bottomMargin = dp(12);
            shell.addView(dock, dockLp);
        }

        selectHomeTab(homeTab);
        refreshActiveTerminalBadge();
        renderAppUpdates();
        renderClipboardShareBanner();

        if (!message.isEmpty()) pendingConnectionMessage = message;
        showConnectionMessage();
    }

    private void selectHomeTab(int tab) {
        homeTab = Math.max(0, Math.min(2, tab));
        backAction = (homeTab == 0) ? null : () -> selectHomeTab(0);
        if (root != null) hideKeyboard();
        boolean wide = homeWideLayout;

        if (homeTabButtons != null) {
            for (int i = 0; i < 3; i++) {
                boolean active = (i == homeTab);
                if (active) {
                    GradientDrawable pill = new GradientDrawable();
                    pill.setCornerRadius(dp(wide ? 12 : 999));
                    pill.setColor(LiquidGlass.withAlpha(LiquidGlass.ACCENT_BLUE, LiquidGlass.isLightTheme() ? 0.12f : 0.20f));
                    pill.setStroke(Math.max(1, dp(0.75f)), LiquidGlass.withAlpha(LiquidGlass.ACCENT_BLUE, LiquidGlass.isLightTheme() ? 0.24f : 0.36f));
                    homeTabButtons[i].setBackground(pill);
                } else {
                    homeTabButtons[i].setBackground(null);
                }
                homeTabIcons[i].setColor(active ? LiquidGlass.ACCENT_BLUE : ui.secondary);
                homeTabLabels[i].setTextColor(active ? LiquidGlass.ACCENT_BLUE : ui.secondary);
                homeTabLabels[i].setTypeface(active ? LiquidGlass.displayBold(this) : LiquidGlass.displaySemiBold(this));
                homeTabLabels[i].setLetterSpacing(0.025f);
            }
        }

        if (homeTabContainer == null) return;
        homeTabContainer.removeAllViews();
        signalBadge = null;
        announcementBadge = null;
        recentGrid = null;
        devicesFilterRow = null;
        devicesSearchInput = null;
        devicesViewToggleIcon = null;
        remote = null;
        connectPasswordField = null;
        connectRememberSwitch = null;
        connectErrorText = null;
        profileLocalIdText = null;
        profileNodeBadge = null;
        profileCopyButton = null;
        aboutUpdateDot = null;
        aboutUpdateRow = null;
        aboutUpdateLabel = null;
        previewCards.clear();

        int bottomPad = wide ? dp(24) : dp(94);
        if (homeTab == 0) {
            homeTabContainer.addView(buildDevicesTab(bottomPad), new FrameLayout.LayoutParams(-1, -1));
        } else if (homeTab == 1) {
            homeTabContainer.addView(buildConnectTab(bottomPad), new FrameLayout.LayoutParams(-1, -1));
        } else {
            homeTabContainer.addView(buildProfileTab(bottomPad), new FrameLayout.LayoutParams(-1, -1));
        }
        renderSignaling();
        renderAnnouncements();
        renderAppUpdates();
    }

    private TextView createSignalPill() {
        TextView pill = text("", 11, true);
        LiquidGlass.applyMicro(pill, 11.5f, false);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(11), 0, dp(11), 0);
        pill.setSingleLine(true);
        pill.setEllipsize(TextUtils.TruncateAt.END);
        pill.setMaxWidth(dp(172));
        LiquidGlass.setTabular(pill);
        LiquidGlass.attachPressFeedback(pill, false);
        pill.setOnClickListener(v -> {
            if (!preferences.getBoolean("networkConsent", false)) consent(this::renderSignaling);
            else if (signalState == 1) toast(L10n.tr("已连接 ") + serverKey());
            else { stopSignaling(); ensureSignaling(); }
        });
        return pill;
    }

    private View buildDevicesTab(int bottomPad) {
        LinearLayout pageCol = column();
        JSONArray records = history.list(serverKey());
        recentPresence.watch(records, android.os.SystemClock.elapsedRealtime());

        // Minimal Top Header: Bold 设备 + Signal Status Pill | ONLY Bell Badge on right
        LinearLayout header = row();
        header.setPadding(dp(18), dp(10), dp(18), dp(10));
        header.setClipChildren(false);
        header.setClipToPadding(false);
        TextView title = text(L10n.tr("设备"), 26, true);
        header.addView(title);
        signalBadge = createSignalPill();
        LinearLayout.LayoutParams sigLp = ui.size(-2, 30);
        sigLp.setMarginStart(dp(10));
        header.addView(signalBadge, sigLp);
        header.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));

        FrameLayout bellButton = (FrameLayout) ui.iconButton("bell", L10n.tr("通知公告"), this::announcements);
        bellButton.setClipChildren(false);
        announcementBadge = text("", 10, true);
        announcementBadge.setTextColor(Color.WHITE);
        announcementBadge.setGravity(Gravity.CENTER);
        announcementBadge.setMinWidth(dp(16));
        announcementBadge.setPadding(dp(4), 0, dp(4), 0);
        announcementBadge.setBackground(ui.background(DANGER_FILL, 12));
        announcementBadge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams badgePos = new FrameLayout.LayoutParams(-2, dp(16), Gravity.TOP | Gravity.END);
        badgePos.topMargin = -dp(3);
        badgePos.setMarginEnd(-dp(5));
        bellButton.addView(announcementBadge, badgePos);
        header.addView(bellButton, ui.size(40, 40));
        pageCol.addView(header);

        // Search Row + Single View Mode Toggle Icon (List <-> Cards)
        LinearLayout searchRow = row();
        searchRow.setPadding(dp(18), 0, dp(18), dp(10));
        LinearLayout searchBox = row();
        searchBox.setPadding(dp(12), 0, dp(8), 0);
        searchBox.setBackground(LiquidGlass.inputFieldDrawable(this, LiquidGlass.R_MD, false));
        searchBox.addView(ui.icon("search", ui.mutedIcon), ui.size(16, 16));
        devicesSearchInput = new EditText(this);
        devicesSearchInput.setHint(L10n.tr("搜索设备、SSH 主机或 IP"));
        devicesSearchInput.setSingleLine(true);
        devicesSearchInput.setTextSize(14);
        devicesSearchInput.setTextColor(ui.ink);
        devicesSearchInput.setHintTextColor(ui.mutedIcon);
        devicesSearchInput.setBackgroundColor(Color.TRANSPARENT);
        devicesSearchInput.setPadding(dp(8), 0, dp(4), 0);
        devicesSearchInput.setText(homeSearchQuery);
        devicesSearchInput.setOnFocusChangeListener((v, focused) ->
                searchBox.setBackground(LiquidGlass.inputFieldDrawable(this, LiquidGlass.R_MD, focused)));
        searchBox.addView(devicesSearchInput, new LinearLayout.LayoutParams(0, dp(42), 1));

        FrameLayout clearSearchBtn = new FrameLayout(this);
        clearSearchBtn.addView(ui.icon("close", ui.mutedIcon), new FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER));
        clearSearchBtn.setVisibility(homeSearchQuery.isEmpty() ? View.GONE : View.VISIBLE);
        clearSearchBtn.setContentDescription(L10n.tr("清除搜索"));
        clearSearchBtn.setOnClickListener(v -> devicesSearchInput.setText(""));
        searchBox.addView(clearSearchBtn, ui.size(30, 30));

        devicesSearchInput.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable s) {
                homeSearchQuery = s.toString();
                clearSearchBtn.setVisibility(homeSearchQuery.isEmpty() ? View.GONE : View.VISIBLE);
                renderRecentConnections();
            }
        });
        searchRow.addView(searchBox, new LinearLayout.LayoutParams(0, dp(42), 1));

        FrameLayout addSshBtn = new FrameLayout(this);
        ui.card(addSshBtn, LiquidGlass.R_MD);
        addSshBtn.addView(ui.icon("terminal", LiquidGlass.ACCENT_BLUE), new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        addSshBtn.setContentDescription(L10n.tr("添加 SSH 主机"));
        addSshBtn.setClickable(true);
        addSshBtn.setFocusable(true);
        LiquidGlass.attachPressFeedback(addSshBtn, true);
        addSshBtn.setOnClickListener(v -> new SshHostEditorDialog(this, null, "", "", record -> renderRecentConnections()).show());
        LinearLayout.LayoutParams sshBtnLp = ui.size(42, 42);
        sshBtnLp.setMarginStart(dp(8));
        searchRow.addView(addSshBtn, sshBtnLp);

        FrameLayout viewToggleBtn = new FrameLayout(this);
        ui.card(viewToggleBtn, LiquidGlass.R_MD);
        devicesViewToggleIcon = ui.icon(homeDeviceViewCards ? "list" : "grid", ui.ink);
        viewToggleBtn.addView(devicesViewToggleIcon, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        viewToggleBtn.setContentDescription(homeDeviceViewCards ? L10n.tr("切换为列表视图") : L10n.tr("切换为卡片视图"));
        viewToggleBtn.setClickable(true);
        viewToggleBtn.setFocusable(true);
        LiquidGlass.attachPressFeedback(viewToggleBtn, true);
        viewToggleBtn.setOnClickListener(v -> {
            homeDeviceViewCards = !homeDeviceViewCards;
            preferences.edit().putBoolean("homeDeviceViewCards", homeDeviceViewCards).apply();
            devicesViewToggleIcon.setName(homeDeviceViewCards ? "list" : "grid");
            viewToggleBtn.setContentDescription(homeDeviceViewCards ? L10n.tr("切换为列表视图") : L10n.tr("切换为卡片视图"));
            renderRecentConnections();
        });
        LinearLayout.LayoutParams toggleLp = ui.size(42, 42);
        toggleLp.setMarginStart(dp(10));
        searchRow.addView(viewToggleBtn, toggleLp);
        pageCol.addView(searchRow);

        // Horizontal Filter Pills Strip (All / Online / Favorites / Custom Groups)
        HorizontalScrollView filterScroll = new HorizontalScrollView(this);
        filterScroll.setHorizontalScrollBarEnabled(false);
        filterScroll.setClipToPadding(false);
        filterScroll.setPadding(dp(18), 0, dp(18), dp(10));
        devicesFilterRow = row();
        filterScroll.addView(devicesFilterRow);
        pageCol.addView(filterScroll, new LinearLayout.LayoutParams(-1, -2));

        // Device List / Card Grid ScrollView
        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setPadding(dp(18), dp(2), dp(18), bottomPad);
        scroll.setScrollBarStyle(View.SCROLLBARS_OUTSIDE_OVERLAY);
        recentGrid = column();
        scroll.addView(recentGrid, new FrameLayout.LayoutParams(-1, -2));
        recentGrid.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int width = right - left;
            if (width <= 0) return;
            int columns = width < dp(300) ? 1 : Math.max(2, Math.min(4, (width + dp(12)) / dp(192)));
            if (columns != recentColumns) {
                recentColumns = columns;
                view.post(() -> { if (view == recentGrid && homeDeviceViewCards) renderRecentConnections(); });
            }
        });
        pageCol.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        renderRecentConnections();
        return pageCol;
    }

    private View buildConnectTab(int bottomPad) {
        LinearLayout pageCol = column();

        // Top Header: Bold 连接 + Signal Status Pill | Right: Scan QR & Import Share
        LinearLayout header = row();
        header.setPadding(dp(18), dp(10), dp(18), dp(12));
        header.addView(text(L10n.tr("连接"), 26, true));
        signalBadge = createSignalPill();
        LinearLayout.LayoutParams sigLp = ui.size(-2, 30);
        sigLp.setMarginStart(dp(10));
        header.addView(signalBadge, sigLp);
        header.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));

        TextView scanQrBtn = text(L10n.tr("扫码"), 12, true);
        scanQrBtn.setTextColor(LiquidGlass.ACCENT_BLUE);
        scanQrBtn.setGravity(Gravity.CENTER);
        scanQrBtn.setPadding(dp(12), 0, dp(12), 0);
        GradientDrawable scanBg = new GradientDrawable();
        scanBg.setCornerRadius(dp(999));
        scanBg.setColor(LiquidGlass.withAlpha(LiquidGlass.ACCENT_BLUE, LiquidGlass.isLightTheme() ? 0.11f : 0.18f));
        scanQrBtn.setBackground(scanBg);
        LiquidGlass.attachPressFeedback(scanQrBtn, false);
        scanQrBtn.setOnClickListener(v -> { hideKeyboard(); openQrScanner(); });
        header.addView(scanQrBtn, ui.size(-2, 32));

        TextView importShareBtn = text(L10n.tr("导入分享"), 12, true);
        importShareBtn.setTextColor(LiquidGlass.ACCENT_BLUE);
        importShareBtn.setGravity(Gravity.CENTER);
        importShareBtn.setPadding(dp(12), 0, dp(12), 0);
        GradientDrawable impBg = new GradientDrawable();
        impBg.setCornerRadius(dp(999));
        impBg.setColor(LiquidGlass.withAlpha(LiquidGlass.ACCENT_BLUE, LiquidGlass.isLightTheme() ? 0.11f : 0.18f));
        importShareBtn.setBackground(impBg);
        LiquidGlass.attachPressFeedback(importShareBtn, false);
        importShareBtn.setOnClickListener(v -> { hideKeyboard(); openImportShareFromClipboardOrManual(); });
        LinearLayout.LayoutParams impLp = ui.size(-2, 32);
        impLp.setMarginStart(dp(8));
        header.addView(importShareBtn, impLp);
        pageCol.addView(header);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setPadding(dp(18), dp(12), dp(18), bottomPad);

        LinearLayout centerWrap = column();
        centerWrap.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout cardHolder = ui.pageColumn(480);

        LinearLayout card = column();
        card.setPadding(dp(20), dp(20), dp(20), dp(20));

        // Level 1 Channel Switcher: CrossDesk 主机 | SSH 直连
        LinearLayout desktopFormBox = column();
        LinearLayout sshFormBox = column();
        sshFormBox.setVisibility(connectChannelIndex == 1 ? View.VISIBLE : View.GONE);
        desktopFormBox.setVisibility(connectChannelIndex == 1 ? View.GONE : View.VISIBLE);

        final TextView[] connectBtnHolder = new TextView[1];
        final TextView[] hintHolder = new TextView[1];
        Runnable syncConnectLabels = () -> {
            if (connectBtnHolder[0] != null) {
                connectBtnHolder[0].setText(connectModeIndex == 2 ? L10n.tr("打开免 SSH 终端 →") : L10n.tr("立即连接 →"));
            }
            if (hintHolder[0] != null) {
                hintHolder[0].setText(connectChannelIndex == 1
                        ? L10n.tr("临时快速直连（不保存凭据）；私钥、2FA 或跳板机请用上方完整配置")
                        : (connectModeIndex == 2
                            ? L10n.tr("无需开启 SSH 服务，通过 CrossDesk 加密隧道免视频流直达宿主持久化终端")
                            : L10n.tr("支持 9 位设备 ID、局域网 IP:端口 或域名直连")));
            }
        };

        SegmentedControl channelSegments = segments(
                new String[]{L10n.tr("CrossDesk 主机"), L10n.tr("SSH 直连")},
                connectChannelIndex, true,
                index -> {
                    connectChannelIndex = index;
                    desktopFormBox.setVisibility(index == 1 ? View.GONE : View.VISIBLE);
                    sshFormBox.setVisibility(index == 1 ? View.VISIBLE : View.GONE);
                    syncConnectLabels.run();
                });
        cardHolder.addView(channelSegments, ui.size(-1, -2));
        ui.gap(cardHolder, 12);

        // Level 2 CrossDesk Target Action: 远程控制 | 仅观看 | 终端
        SegmentedControl modeSegments = segments(
                new String[]{L10n.tr("远程控制"), L10n.tr("仅观看"), L10n.tr("终端")},
                connectModeIndex, true,
                index -> {
                    connectModeIndex = index;
                    if (index == 0) connectViewOnly = false;
                    else if (index == 1) connectViewOnly = true;
                    syncConnectLabels.run();
                });
        desktopFormBox.addView(modeSegments, ui.size(-1, -2));
        ui.gap(desktopFormBox, 18);

        // --- Minimal One-Shot Quick SSH Form (Mode == SSH) ---
        TextView sshTargetLbl = text(L10n.tr("SSH 目标地址 (user@host:port)"), 12, true);
        LiquidGlass.applyMicro(sshTargetLbl, 12f, false);
        sshTargetLbl.setTextColor(ui.secondary);
        sshFormBox.addView(sshTargetLbl);
        ui.gap(sshFormBox, 7);

        LinearLayout sshTargetBox = row();
        sshTargetBox.setPadding(dp(14), 0, dp(8), 0);
        sshTargetBox.setBackground(LiquidGlass.inputFieldDrawable(this, LiquidGlass.R_MD, false));
        EditText sshTargetInput = new EditText(this);
        sshTargetInput.setHint("root@192.168.1.10:22");
        sshTargetInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        sshTargetInput.setSingleLine(true);
        sshTargetInput.setTextColor(ui.ink);
        sshTargetInput.setHintTextColor(ui.mutedIcon);
        sshTargetInput.setBackgroundColor(Color.TRANSPARENT);
        LiquidGlass.applyMono(sshTargetInput, 15f, true);
        sshTargetInput.setOnFocusChangeListener((v, focused) ->
                sshTargetBox.setBackground(LiquidGlass.inputFieldDrawable(this, LiquidGlass.R_MD, focused)));
        sshTargetBox.addView(sshTargetInput, new LinearLayout.LayoutParams(0, dp(50), 1));

        TextView sshPasteBtn = text(L10n.tr("粘贴"), 12, true);
        sshPasteBtn.setTextColor(LiquidGlass.ACCENT_CYAN);
        sshPasteBtn.setGravity(Gravity.CENTER);
        sshPasteBtn.setPadding(dp(11), 0, dp(11), 0);
        GradientDrawable sshPasteBg = new GradientDrawable();
        sshPasteBg.setCornerRadius(dp(999));
        sshPasteBg.setColor(LiquidGlass.withAlpha(LiquidGlass.ACCENT_CYAN, LiquidGlass.isLightTheme() ? 0.10f : 0.16f));
        sshPasteBtn.setBackground(sshPasteBg);
        LiquidGlass.attachPressFeedback(sshPasteBtn, false);
        sshPasteBtn.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence clip = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
                String textVal = clip == null ? "" : clip.toString().trim();
                if (!textVal.isEmpty()) {
                    sshTargetInput.setText(textVal);
                    sshTargetInput.setSelection(sshTargetInput.getText().length());
                }
            }
        });
        sshTargetBox.addView(sshPasteBtn, ui.size(-2, 30));
        sshFormBox.addView(sshTargetBox, ui.size(-1, 52));
        ui.gap(sshFormBox, 14);

        TextView sshPwdLbl = text(L10n.tr("SSH 登录密码"), 12, true);
        LiquidGlass.applyMicro(sshPwdLbl, 12f, false);
        sshPwdLbl.setTextColor(ui.secondary);
        sshFormBox.addView(sshPwdLbl);
        ui.gap(sshFormBox, 7);

        LinearLayout sshPwdBox = row();
        sshPwdBox.setPadding(dp(14), 0, dp(6), 0);
        sshPwdBox.setBackground(LiquidGlass.inputFieldDrawable(this, LiquidGlass.R_MD, false));
        EditText sshPwdInput = new EditText(this);
        sshPwdInput.setHint(L10n.tr("输入 SSH 登录密码"));
        sshPwdInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        sshPwdInput.setTransformationMethod(PasswordTransformationMethod.getInstance());
        sshPwdInput.setSingleLine(true);
        sshPwdInput.setTextSize(14);
        sshPwdInput.setTextColor(ui.ink);
        sshPwdInput.setHintTextColor(ui.mutedIcon);
        sshPwdInput.setBackgroundColor(Color.TRANSPARENT);
        sshPwdInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        sshPwdInput.setOnFocusChangeListener((v, focused) ->
                sshPwdBox.setBackground(LiquidGlass.inputFieldDrawable(this, LiquidGlass.R_MD, focused)));
        sshPwdBox.addView(sshPwdInput, new LinearLayout.LayoutParams(0, dp(48), 1));

        MobileUi.Icon sshEyeIcon = ui.icon("eye", ui.secondary);
        FrameLayout sshEyeBtn = new FrameLayout(this);
        sshEyeBtn.addView(sshEyeIcon, new FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER));
        sshEyeBtn.setContentDescription(L10n.tr("显示密码"));
        sshEyeBtn.setClickable(true);
        sshEyeBtn.setFocusable(true);
        sshEyeBtn.setOnClickListener(v -> {
            boolean hidden = sshPwdInput.getTransformationMethod() != null;
            sshPwdInput.setTransformationMethod(hidden ? null : PasswordTransformationMethod.getInstance());
            sshEyeIcon.setName(hidden ? "eye_off" : "eye");
            sshPwdInput.setSelection(sshPwdInput.length());
        });
        sshPwdBox.addView(sshEyeBtn, ui.size(38, 38));
        sshFormBox.addView(sshPwdBox, ui.size(-1, 48));
        ui.gap(sshFormBox, 16);

        TextView sshConnectBtn = ui.primary(L10n.tr("连接 SSH 终端 →"), () -> {
            String raw = sshTargetInput.getText().toString().trim();
            if (raw.isEmpty()) { toast(L10n.tr("请输入 SSH 地址")); return; }
            try {
                JSONObject parsed = new JSONObject(UuSshNative.parseQuickTarget(raw));
                if (!parsed.optBoolean("ok") || parsed.optString("host").isEmpty()) {
                    toast(L10n.tr("格式无效，请使用 user@host:port 或 ssh -p 22 user@host"));
                    return;
                }
                String h = parsed.optString("host");
                String u = parsed.optString("username", "root");
                if (u.isEmpty()) u = "root";
                int p = parsed.optInt("port", 22);
                if (p <= 0) p = 22;
                hideKeyboard();
                ensureTerminalOverlay().openQuickSsh(
                        h, p, u, "password",
                        sshPwdInput.getText().toString(),
                        "", "", false);
                sshPwdInput.setText("");
            } catch (Exception e) {
                toast(L10n.tr("SSH 目标解析失败"));
            }
        });
        sshFormBox.addView(sshConnectBtn, ui.size(-1, 48));
        ui.gap(sshFormBox, 10);

        TextView fullSshConfigLink = text(L10n.tr("需要私钥 / 2FA / 跳板机或保存主机？完整配置 →"), 12, true);
        fullSshConfigLink.setTextColor(LiquidGlass.ACCENT_CYAN);
        fullSshConfigLink.setGravity(Gravity.CENTER);
        fullSshConfigLink.setPadding(dp(8), dp(6), dp(8), dp(2));
        fullSshConfigLink.setOnClickListener(v -> {
            hideKeyboard();
            new SshHostEditorDialog(this, null, "", "", rec -> {
                renderRecentConnections();
                ensureTerminalOverlay().openSshHost(rec);
            }).show();
        });
        sshFormBox.addView(fullSshConfigLink, ui.size(-1, -2));
        card.addView(sshFormBox);
        card.addView(desktopFormBox);

        // Target Input + Inline Paste Button
        TextView targetLabel = text(L10n.tr("设备 ID、IP 或域名"), 12, true);
        LiquidGlass.applyMicro(targetLabel, 12f, false);
        targetLabel.setTextColor(ui.secondary);
        desktopFormBox.addView(targetLabel);
        ui.gap(desktopFormBox, 7);

        LinearLayout targetBox = row();
        targetBox.setPadding(dp(14), 0, dp(8), 0);
        targetBox.setBackground(LiquidGlass.inputFieldDrawable(this, LiquidGlass.R_MD, false));
        remote = new EditText(this);
        remote.setHint("123 456 789");
        remote.setContentDescription(L10n.tr("设备 ID、IP 或域名"));
        remote.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        remote.setImeOptions(remote.getImeOptions() | android.view.inputmethod.EditorInfo.IME_FLAG_FORCE_ASCII);
        remote.setSingleLine(true);
        remote.setTextColor(ui.ink);
        remote.setHintTextColor(ui.mutedIcon);
        remote.setBackgroundColor(Color.TRANSPARENT);
        LiquidGlass.applyMono(remote, 17.5f, true);
        remote.setLetterSpacing(0.04f);
        remote.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        remote.setOnFocusChangeListener((v, focused) ->
                targetBox.setBackground(LiquidGlass.inputFieldDrawable(this, LiquidGlass.R_MD, focused)));
        remote.setText(formatId(preferences.getString("lastRemote", "")));
        targetBox.addView(remote, new LinearLayout.LayoutParams(0, dp(50), 1));

        TextView pasteBtn = text(L10n.tr("粘贴"), 12, true);
        pasteBtn.setTextColor(LiquidGlass.ACCENT_BLUE);
        pasteBtn.setGravity(Gravity.CENTER);
        pasteBtn.setPadding(dp(11), 0, dp(11), 0);
        GradientDrawable pasteBg = new GradientDrawable();
        pasteBg.setCornerRadius(dp(999));
        pasteBg.setColor(LiquidGlass.withAlpha(LiquidGlass.ACCENT_BLUE, LiquidGlass.isLightTheme() ? 0.10f : 0.16f));
        pasteBtn.setBackground(pasteBg);
        LiquidGlass.attachPressFeedback(pasteBtn, false);
        pasteBtn.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence clip = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
                String textVal = clip == null ? "" : clip.toString().trim();
                if (!textVal.isEmpty()) {
                    RemoteShareSupport.Payload share = RemoteShareSupport.extractAndParse(textVal);
                    if (share != null) {
                        hideKeyboard();
                        showShareImportDialog(share);
                        return;
                    }
                    remote.setText(formatId(textVal));
                    remote.setSelection(remote.getText().length());
                }
            }
        });
        targetBox.addView(pasteBtn, ui.size(-2, 30));
        desktopFormBox.addView(targetBox, ui.size(-1, 52));
        ui.gap(desktopFormBox, 16);

        // Optional Inline Password + Eye Toggle
        TextView pwdLabel = text(L10n.tr("访问密码（选填）"), 12, true);
        LiquidGlass.applyMicro(pwdLabel, 12f, false);
        pwdLabel.setTextColor(ui.secondary);
        desktopFormBox.addView(pwdLabel);
        ui.gap(desktopFormBox, 7);

        LinearLayout pwdBox = row();
        pwdBox.setPadding(dp(14), 0, dp(6), 0);
        pwdBox.setBackground(LiquidGlass.inputFieldDrawable(this, LiquidGlass.R_MD, false));
        connectPasswordField = new EditText(this);
        connectPasswordField.setHint(L10n.tr("留空将使用已保存密码或连接时提示"));
        connectPasswordField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        connectPasswordField.setSingleLine(true);
        connectPasswordField.setTextSize(14);
        connectPasswordField.setTextColor(ui.ink);
        connectPasswordField.setHintTextColor(ui.mutedIcon);
        connectPasswordField.setBackgroundColor(Color.TRANSPARENT);
        connectPasswordField.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        connectPasswordField.setOnFocusChangeListener((v, focused) ->
                pwdBox.setBackground(LiquidGlass.inputFieldDrawable(this, LiquidGlass.R_MD, focused)));
        pwdBox.addView(connectPasswordField, new LinearLayout.LayoutParams(0, dp(48), 1));

        MobileUi.Icon eyeIcon = ui.icon("eye", ui.secondary);
        FrameLayout eyeBtn = new FrameLayout(this);
        eyeBtn.addView(eyeIcon, new FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER));
        eyeBtn.setContentDescription(L10n.tr("显示密码"));
        eyeBtn.setClickable(true);
        eyeBtn.setFocusable(true);
        eyeBtn.setOnClickListener(v -> {
            boolean hidden = connectPasswordField.getTransformationMethod() != null;
            connectPasswordField.setTransformationMethod(hidden ? null : PasswordTransformationMethod.getInstance());
            eyeIcon.setName(hidden ? "eye_off" : "eye");
            connectPasswordField.setSelection(connectPasswordField.length());
        });
        pwdBox.addView(eyeBtn, ui.size(38, 38));
        desktopFormBox.addView(pwdBox, ui.size(-1, 48));
        ui.gap(desktopFormBox, 14);

        // Save Password Toggle
        LinearLayout saveRow = row();
        saveRow.setPadding(dp(2), dp(4), dp(2), dp(4));
        saveRow.addView(text(L10n.tr("保存密码到本机"), 14, false), new LinearLayout.LayoutParams(0, -2, 1));
        connectRememberSwitch = new LiquidGlass.GlassSwitch(this);
        connectRememberSwitch.setContentDescription(L10n.tr("保存密码到本机"));
        connectRememberSwitch.setChecked(true, false, false);
        saveRow.addView(connectRememberSwitch);
        desktopFormBox.addView(saveRow);

        connectErrorText = text("", 12, false);
        connectErrorText.setTextColor(ui.red);
        connectErrorText.setPadding(dp(2), dp(6), dp(2), 0);
        connectErrorText.setVisibility(View.GONE);
        desktopFormBox.addView(connectErrorText);
        ui.gap(desktopFormBox, 16);

        TextView connectBtn = ui.primary(connectModeIndex == 2 ? L10n.tr("打开免 SSH 终端 →") : L10n.tr("立即连接 →"), this::submitQuickConnect);
        connectBtnHolder[0] = connectBtn;
        connectBtn.setContentDescription(L10n.tr("立即连接"));
        desktopFormBox.addView(connectBtn, ui.size(-1, 48));

        Runnable updateEnabled = () -> {
            boolean empty = id().isEmpty();
            connectBtn.setEnabled(!empty);
            connectBtn.setAlpha(empty ? 0.38f : 1f);
        };
        updateEnabled.run();
        remote.addTextChangedListener(new TextWatcher() {
            boolean editing;
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (connectErrorText != null) connectErrorText.setVisibility(View.GONE);
                updateEnabled.run();
            }
            public void afterTextChanged(Editable value) {
                if (editing) return;
                String formatted = formatId(value.toString());
                if (!formatted.equals(value.toString())) {
                    editing = true;
                    int cursor = remote.getSelectionStart();
                    int digits = value.subSequence(0, Math.max(0, cursor)).toString().replaceAll("[^0-9]", "").length();
                    remote.setText(formatted);
                    remote.setSelection(Math.min(formatted.length(), digits + Math.max(0, digits - 1) / 3));
                    editing = false;
                }
            }
        });
        connectPasswordField.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (connectErrorText != null) connectErrorText.setVisibility(View.GONE);
            }
            public void afterTextChanged(Editable s) {}
        });

        cardHolder.addView(ui.shadowCard(card, LiquidGlass.R_2XL));
        ui.gap(cardHolder, 16);
        TextView hint = text(L10n.tr("支持 9 位设备 ID、局域网 IP:端口 或域名直连"), 12, false);
        hintHolder[0] = hint;
        syncConnectLabels.run();
        hint.setTextColor(ui.mutedIcon);
        hint.setGravity(Gravity.CENTER);
        cardHolder.addView(hint, new LinearLayout.LayoutParams(-1, -2));

        centerWrap.addView(cardHolder, new LinearLayout.LayoutParams(-1, -2));
        scroll.addView(centerWrap);
        pageCol.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        return pageCol;
    }

    private void submitQuickConnect() {
        String targetInput = id();
        String inlinePwd = connectPasswordField != null ? connectPasswordField.getText().toString() : "";
        boolean rememberInline = connectRememberSwitch == null || connectRememberSwitch.isChecked();
        boolean terminalOnly = (connectModeIndex == 2);
        boolean viewOnly = !terminalOnly && connectViewOnly;
        if (!inlinePwd.isEmpty()) {
            if (inlinePwd.length() > 128 || inlinePwd.contains("@") || (targetInput.contains(":") && !inlinePwd.matches("[a-zA-Z0-9]{6}"))) {
                if (connectErrorText != null) {
                    connectErrorText.setText(L10n.tr(targetInput.contains(":") ? "访问密码必须为 6 位英文字母或数字，区分大小写。" : "请输入有效访问密码"));
                    connectErrorText.setVisibility(View.VISIBLE);
                }
                return;
            }
            if (connectPasswordField != null) connectPasswordField.setText("");
            promptConnectionWithInlinePassword(targetInput, inlinePwd, rememberInline, viewOnly, terminalOnly);
        } else {
            promptConnection(targetInput, viewOnly, terminalOnly);
        }
    }

    private void promptConnectionWithInlinePassword(String idInput, String inlinePwd, boolean rememberInline, boolean viewOnly, boolean terminalOnly) {
        if (session != null || (passwordDialog != null && passwordDialog.isShowing()) ||
                (privacyDialog != null && privacyDialog.isShowing())) return;
        hideKeyboard();
        final String target = idInput.matches("[0-9]{9}") ? idInput : NativeSession.directEndpoint(idInput);
        if (target.isEmpty()) {
            if (connectErrorText != null) {
                connectErrorText.setText(L10n.tr("请输入设备 ID、IP 或域名"));
                connectErrorText.setVisibility(View.VISIBLE);
            }
            return;
        }
        Runnable launch = () -> {
            expectedHostKey = RecentConnections.fingerprint(history.find(serverKey(), target));
            rememberPassword = rememberInline;
            begin(target, inlinePwd, false, viewOnly, terminalOnly);
        };
        if (!preferences.getBoolean("networkConsent", false)) {
            consent(launch);
            return;
        }
        launch.run();
    }

    private View buildProfileTab(int bottomPad) {
        LinearLayout pageCol = column();

        // Minimal Top Header: Bold 我的 | EMPTY Right Side
        LinearLayout header = row();
        header.setPadding(dp(18), dp(10), dp(18), dp(10));
        header.addView(text(L10n.tr("我的"), 26, true));
        pageCol.addView(header);

        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setPadding(dp(18), dp(4), dp(18), bottomPad);

        LinearLayout centerWrap = column();
        centerWrap.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout content = ui.pageColumn(720);

        // 1. Ultra-Compact Local Identity Card
        LinearLayout idCard = column();
        idCard.setPadding(dp(18), dp(16), dp(18), dp(16));
        LinearLayout idTop = row();
        TextView idCap = text(L10n.tr("本机设备 ID"), 12, true);
        LiquidGlass.applyMicro(idCap, 12f, false);
        idCap.setTextColor(ui.secondary);
        idTop.addView(idCap, new LinearLayout.LayoutParams(0, -2, 1));
        profileNodeBadge = text("", 11, true);
        LiquidGlass.applyMicro(profileNodeBadge, 11f, false);
        profileNodeBadge.setGravity(Gravity.CENTER_VERTICAL);
        profileNodeBadge.setPadding(dp(10), 0, dp(10), 0);
        profileNodeBadge.setSingleLine(true);
        idTop.addView(profileNodeBadge, ui.size(-2, 26));
        idCard.addView(idTop);
        ui.gap(idCard, 10);

        LinearLayout idMain = row();
        profileLocalIdText = text("", 22, true);
        LiquidGlass.applyMono(profileLocalIdText, 22f, true);
        profileLocalIdText.setLetterSpacing(0.06f);
        profileLocalIdText.setSingleLine(true);
        profileLocalIdText.setEllipsize(TextUtils.TruncateAt.END);
        profileLocalIdText.setOnClickListener(v -> {
            if (!preferences.getBoolean("networkConsent", false)) consent(this::renderSignaling);
        });
        idMain.addView(profileLocalIdText, new LinearLayout.LayoutParams(0, -2, 1));

        profileCopyButton = text(L10n.tr("复制"), 12, true);
        profileCopyButton.setTextColor(LiquidGlass.ACCENT_BLUE);
        profileCopyButton.setGravity(Gravity.CENTER);
        profileCopyButton.setPadding(dp(12), 0, dp(12), 0);
        GradientDrawable copyBg = new GradientDrawable();
        copyBg.setCornerRadius(dp(999));
        copyBg.setColor(LiquidGlass.withAlpha(LiquidGlass.ACCENT_BLUE, LiquidGlass.isLightTheme() ? 0.10f : 0.16f));
        profileCopyButton.setBackground(copyBg);
        LiquidGlass.attachPressFeedback(profileCopyButton, false);
        profileCopyButton.setOnClickListener(v -> {
            if (localIdentity.isEmpty()) return;
            ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                    .setPrimaryClip(ClipData.newPlainText("CrossDesk", localIdentity));
            toast(L10n.tr("本机 ID 已复制"));
        });
        LinearLayout.LayoutParams copyLp = ui.size(-2, 32);
        copyLp.setMarginStart(dp(10));
        idMain.addView(profileCopyButton, copyLp);
        idCard.addView(idMain);
        content.addView(ui.shadowCard(idCard, LiquidGlass.R_2XL));
        ui.gap(content, 16);

        // 2. Single Inline Appearance Card (ONLY Theme Switcher in Android App)
        LinearLayout appearCard = row();
        appearCard.setPadding(dp(14), dp(11), dp(14), dp(11));
        ui.card(appearCard, LiquidGlass.R_XL);
        appearCard.addView(iconBadge("palette", LiquidGlass.ACCENT_VIOLET), ui.size(32, 32));
        TextView appearTitle = text(L10n.tr("外观"), 15, true);
        appearTitle.setPadding(dp(11), 0, dp(8), 0);
        appearCard.addView(appearTitle, new LinearLayout.LayoutParams(0, -2, 1));
        SegmentedControl themeSegments = segments(
                new String[]{L10n.tr("自动"), L10n.tr("浅色"), L10n.tr("深色")},
                themeMode.ordinal(), true, index -> {
                    themeMode = ThemeMode.CHOICES[index];
                    ThemeMode.save(preferences, themeMode);
                    ThemeMode.applyToSystem(this, themeMode);
                    LiquidGlass.applyThemeChoice(this, themeMode);
                    if (themeChanged()) recreateForTheme();
                });
        appearCard.addView(themeSegments, ui.size(186, -2));
        content.addView(appearCard, ui.size(-1, -2));
        ui.gap(content, 16);

        // 3. 4 Categorized Non-Overlapping Settings Sub-Pages
        LinearLayout menuCard = column();
        ui.card(menuCard, LiquidGlass.R_XL);

        addProfileMenuRow(menuCard, "sliders", LiquidGlass.ACCENT_BLUE,
                L10n.tr("操控与画面"), controlsSummary(), false, () -> controlsSettingsPage(null, false));
        ui.divider(menuCard);
        addProfileMenuRow(menuCard, "network", LiquidGlass.ACCENT_CYAN,
                L10n.tr("网络与服务器"), networkSummary(), false, this::networkSettingsPage);
        ui.divider(menuCard);
        addProfileMenuRow(menuCard, "shield", LiquidGlass.ACCENT_EMERALD,
                L10n.tr("隐私与安全"), privacySummary(), false, this::privacySecurityPage);
        ui.divider(menuCard);
        LinearLayout aboutRow = addProfileMenuRow(menuCard, "info", LiquidGlass.ACCENT_AMBER,
                L10n.tr("关于与更新"), "v" + applicationVersion(), true, this::about);
        aboutUpdateRow = aboutRow;
        content.addView(menuCard, ui.size(-1, -2));

        centerWrap.addView(content, new LinearLayout.LayoutParams(-1, -2));
        scroll.addView(centerWrap);
        pageCol.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        return pageCol;
    }

    private View iconBadge(String iconName, int accentColor) {
        FrameLayout box = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(9));
        bg.setColor(LiquidGlass.withAlpha(accentColor, LiquidGlass.isLightTheme() ? 0.12f : 0.18f));
        box.setBackground(bg);
        box.addView(ui.icon(iconName, accentColor), new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
        return box;
    }

    private LinearLayout addProfileMenuRow(LinearLayout parent, String iconName, int accentColor,
                                           String title, String summary, boolean isAboutRow, Runnable action) {
        LinearLayout item = row();
        item.setPadding(dp(14), dp(13), dp(12), dp(13));
        item.setMinimumHeight(dp(52));
        item.setClickable(true);
        item.setFocusable(true);
        LiquidGlass.attachPressFeedback(item, false);
        item.addView(iconBadge(iconName, accentColor), ui.size(32, 32));
        TextView titleView = text(title, 15, true);
        titleView.setPadding(dp(12), 0, dp(8), 0);
        item.addView(titleView, new LinearLayout.LayoutParams(0, -2, 1));
        if (isAboutRow) {
            aboutUpdateDot = updateDot();
            LinearLayout.LayoutParams dotLp = ui.size(8, 8);
            dotLp.setMarginEnd(dp(6));
            item.addView(aboutUpdateDot, dotLp);
            aboutUpdateLabel = text(L10n.tr("有新版本"), 12, true);
            aboutUpdateLabel.setTextColor(ui.red);
            aboutUpdateLabel.setPadding(0, 0, dp(6), 0);
            item.addView(aboutUpdateLabel);
        }
        TextView detailView = text(summary, 12, false);
        if (summary.startsWith("v")) {
            LiquidGlass.applyMono(detailView, 11.5f, false);
        } else {
            LiquidGlass.setTabular(detailView);
        }
        detailView.setTextColor(ui.secondary);
        detailView.setSingleLine(true);
        detailView.setEllipsize(TextUtils.TruncateAt.END);
        detailView.setMaxWidth(dp(150));
        item.addView(detailView);
        TextView chevron = text(" ›", 20, false);
        chevron.setTextColor(ui.mutedIcon);
        item.addView(chevron);
        item.setContentDescription(title + (summary.isEmpty() ? "" : "，" + summary));
        item.setOnClickListener(v -> action.run());
        parent.addView(item);
        return item;
    }

    static int readControlMode(SharedPreferences sp) {
        if (sp.contains(CONTROL_MODE)) {
            return Math.max(0, Math.min(2, sp.getInt(CONTROL_MODE, 0)));
        }
        if (sp.getBoolean("gameMode", false)) return 2;
        if (sp.contains("relativeMouse")) return sp.getBoolean("relativeMouse", false) ? 1 : 0;
        return 0;
    }

    static int readVirtualMouseStyle(SharedPreferences sp) {
        if (sp.contains(VIRTUAL_MOUSE_STYLE)) {
            return sp.getInt(VIRTUAL_MOUSE_STYLE, 0) == 1 ? 1 : 0;
        }
        return sp.getBoolean(VirtualMousePreference.FIXED_POINTER_KEY, false) ? 1 : 0;
    }

    static int readPhysicalMouseMode(SharedPreferences sp) {
        return Math.max(0, Math.min(2, sp.getInt(PHYSICAL_MOUSE_MODE, 0)));
    }

    static int readGameMouseSpeedPct(SharedPreferences sp) {
        return Math.max(20, Math.min(300, sp.getInt(GAME_MOUSE_SPEED_PCT, 100)));
    }

    private String controlsSummary() {
        int cm = readControlMode(preferences);
        String mode = cm == 2 ? L10n.tr("游戏键鼠") : cm == 1 ? L10n.tr("鼠标指针") : L10n.tr("屏幕触控");
        RemoteVideoSettings vs = loadVideoDefaults(preferences);
        String q = vs.selection.quality == 0 ? L10n.tr("流畅") : vs.selection.quality == 2 ? L10n.tr("高清") : L10n.tr("均衡");
        return mode + " · " + q + " " + vs.selection.frameRate + "fps";
    }

    private String networkSummary() {
        boolean custom = !host.equals("api.crossdesk.cn") || port != 9099;
        String srv = custom ? host : L10n.tr("默认节点");
        String proxy = preferences.getString(NativeSession.PROXY_PREFERENCE, "");
        String route = !proxy.isEmpty() ? L10n.tr("代理")
                : preferences.getBoolean(NativeSession.FORCE_RELAY_PREFERENCE, false) ? L10n.tr("中继") : L10n.tr("直连");
        return srv + " · " + route;
    }

    private String privacySummary() {
        String auth = preferences.getBoolean("networkConsent", false) ? L10n.tr("已授权") : L10n.tr("未授权");
        String prev = previews != null && previews.enabled() ? L10n.tr("预览开") : L10n.tr("预览关");
        return auth + " · " + prev;
    }

    private void showConnectionMessage(){
        if(pendingConnectionMessage.isEmpty()||!foreground||isFinishing()||isDestroyed())return;
        if(connectionDialog!=null)connectionDialog.dismiss();
        String msg = pendingConnectionMessage;
        pendingConnectionMessage="";
        connectionDialog = new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.WARNING_AMBER)
                .setTitle(L10n.tr("连接提示"))
                .setMessage(msg)
                .setNeutral(L10n.tr("复制最近故障信息"), () -> copyDiagnostics(true))
                .setPositive(L10n.tr("确定"), null)
                .setOnDismissListener(dialog -> connectionDialog = null)
                .show();
    }
    private String id(){
        if (remote == null) return "";
        String value=remote.getText().toString().trim();
        return value.matches("[0-9 ]+")?value.replace(" ",""):value;
    }
    static String formatId(String value) {
        String target = value.replace(" ", "");
        return target.matches("[0-9]{1,9}") ? target.replaceAll("(.{3})(?=.)", "$1 ") : value;
    }

    private void renderFilterPills(JSONArray all, int sshCount, int onlineCount, int favoriteCount, Set<String> groups) {
        if (devicesFilterRow == null) return;
        devicesFilterRow.removeAllViews();
        int totalCount = all.length() + sshCount;
        if (totalCount == 0) {
            devicesFilterRow.setVisibility(View.GONE);
            return;
        }
        devicesFilterRow.setVisibility(View.VISIBLE);
        addFilterPill(L10n.tr("全部") + " " + totalCount, "all", 0, null);
        addFilterPill(L10n.tr("桌面") + " " + all.length(), "desktop", 0, null);
        addFilterPill(L10n.tr("纯终端") + " " + sshCount, "ssh", LiquidGlass.ACCENT_CYAN, null);
        addFilterPill(L10n.tr("在线") + " " + onlineCount, "online", LiquidGlass.ACCENT_EMERALD, null);
        addFilterPill(favoriteCount > 0 ? "★ " + L10n.tr("收藏") + " " + favoriteCount : "★ " + L10n.tr("收藏"), "favorites", 0, null);
        boolean hasUngrouped = false;
        for (int i = 0; i < all.length(); i++) {
            JSONObject item = all.optJSONObject(i);
            if (item != null && RecentConnections.groups(item).isEmpty()) { hasUngrouped = true; break; }
        }
        for (String group : groups) {
            addFilterPill(group, "group:" + group, 0, group);
        }
        if (!groups.isEmpty() && hasUngrouped) {
            addFilterPill(L10n.tr("未分组"), "ungrouped", 0, null);
        }
    }

    private void addFilterPill(String label, String key, int dotColor, String deletableGroup) {
        boolean selected = key.equals(homeFilterMode);
        LinearLayout pill = row();
        pill.setPadding(dp(12), 0, dp(12), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(999));
        if (selected) {
            bg.setColors(new int[]{LiquidGlass.ACCENT_BLUE, LiquidGlass.ACCENT_BLUE_DEEP});
            bg.setOrientation(GradientDrawable.Orientation.TL_BR);
        } else {
            bg.setColor(LiquidGlass.INSET_CARD);
            bg.setStroke(Math.max(1, dp(0.75f)), LiquidGlass.CARD_STROKE);
        }
        pill.setBackground(bg);
        if (dotColor != 0) {
            View dot = new View(this);
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            d.setColor(selected ? LiquidGlass.INK_ON_PRIMARY : dotColor);
            dot.setBackground(d);
            LinearLayout.LayoutParams dlp = ui.size(6, 6);
            dlp.setMarginEnd(dp(5));
            pill.addView(dot, dlp);
        }
        TextView tv = text(label, 12, selected);
        tv.setTextColor(selected ? LiquidGlass.INK_ON_PRIMARY : ui.secondary);
        tv.setSingleLine(true);
        pill.addView(tv);
        pill.setClickable(true);
        pill.setFocusable(true);
        LiquidGlass.attachPressFeedback(pill, false);
        pill.setOnClickListener(v -> {
            if (!key.equals(homeFilterMode)) {
                homeFilterMode = key;
                renderRecentConnections();
            }
        });
        if (deletableGroup != null) {
            String server = serverKey();
            pill.setOnLongClickListener(v -> {
                confirmDeleteGroup(server, deletableGroup);
                return true;
            });
        }
        LinearLayout.LayoutParams lp = ui.size(-2, 32);
        lp.setMarginEnd(dp(8));
        devicesFilterRow.addView(pill, lp);
    }

    private void renderRecentConnections(){
        if (recentGrid == null) return;
        long now = android.os.SystemClock.elapsedRealtime();
        JSONArray all = history.list(serverKey());
        List<SshHostStore.HostRecord> allSsh = SshHostStore.get(this).standaloneHosts();
        Set<String> availableGroups = RecentConnections.availableGroups(all);
        if (homeFilterMode.startsWith("group:") && !availableGroups.contains(homeFilterMode.substring(6))) {
            homeFilterMode = "all";
        }
        int onlineCount = 0, favoriteCount = 0;
        for (SshHostStore.HostRecord h : allSsh) { if (h.favorite) favoriteCount++; }
        List<JSONObject> favOnline = new ArrayList<>(), favOffline = new ArrayList<>(),
                normOnline = new ArrayList<>(), normOffline = new ArrayList<>();
        for (int i = 0; i < all.length(); i++) {
            JSONObject item = all.optJSONObject(i);
            if (item == null) continue;
            String id = item.optString("id");
            boolean online = recentPresence.isOnline(id, now);
            boolean fav = RecentConnections.isFavorite(item);
            if (online) onlineCount++;
            if (fav) favoriteCount++;
            if (fav && online) favOnline.add(item);
            else if (fav) favOffline.add(item);
            else if (online) normOnline.add(item);
            else normOffline.add(item);
        }
        renderFilterPills(all, allSsh.size(), onlineCount, favoriteCount, availableGroups);

        List<JSONObject> ordered = new ArrayList<>(all.length());
        ordered.addAll(favOnline);
        ordered.addAll(favOffline);
        ordered.addAll(normOnline);
        ordered.addAll(normOffline);

        String q = homeSearchQuery == null ? "" : homeSearchQuery.trim().toLowerCase(java.util.Locale.ROOT);
        String compactQ = q.replace(" ", "");
        List<JSONObject> filtered = new ArrayList<>();
        if (!"ssh".equals(homeFilterMode)) {
            for (JSONObject item : ordered) {
                String id = item.optString("id");
                boolean online = recentPresence.isOnline(id, now);
                boolean fav = RecentConnections.isFavorite(item);
                Set<String> groups = RecentConnections.groups(item);
                if ("online".equals(homeFilterMode) && !online) continue;
                if ("favorites".equals(homeFilterMode) && !fav) continue;
                if ("ungrouped".equals(homeFilterMode) && !groups.isEmpty()) continue;
                if (homeFilterMode.startsWith("group:") && !groups.contains(homeFilterMode.substring(6))) continue;
                if (!q.isEmpty()) {
                    String name = RecentConnections.displayName(item).toLowerCase(java.util.Locale.ROOT);
                    String rawName = item.optString("name").toLowerCase(java.util.Locale.ROOT);
                    String idLower = id.toLowerCase(java.util.Locale.ROOT);
                    boolean groupMatch = false;
                    for (String g : groups) {
                        if (g.toLowerCase(java.util.Locale.ROOT).contains(q)) { groupMatch = true; break; }
                    }
                    if (!name.contains(q) && !rawName.contains(q) && !idLower.contains(compactQ) && !groupMatch) continue;
                }
                filtered.add(item);
            }
        }

        List<SshHostStore.HostRecord> filteredSsh = new ArrayList<>();
        if ("all".equals(homeFilterMode) || "ssh".equals(homeFilterMode) || "favorites".equals(homeFilterMode)) {
            for (SshHostStore.HostRecord h : allSsh) {
                if ("favorites".equals(homeFilterMode) && !h.favorite) continue;
                if (!q.isEmpty()) {
                    String dn = h.displayName().toLowerCase(java.util.Locale.ROOT);
                    String hn = h.host.toLowerCase(java.util.Locale.ROOT);
                    String un = h.username.toLowerCase(java.util.Locale.ROOT);
                    if (!dn.contains(q) && !hn.contains(q) && !un.contains(q)) continue;
                }
                filteredSsh.add(h);
            }
        }

        recentGrid.removeAllViews();
        previewCards.clear();

        if (all.length() == 0 && allSsh.isEmpty()) {
            LinearLayout empty = column();
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.setPadding(dp(24), dp(36), dp(24), dp(36));
            ui.card(empty, LiquidGlass.R_XL);
            empty.addView(ui.icon("display", LiquidGlass.withAlpha(LiquidGlass.ACCENT_BLUE, 0.78f)), ui.size(38, 38));
            ui.gap(empty, 12);
            TextView emptyTitle = text(L10n.tr("还没有设备或 SSH 主机"), 17, true);
            emptyTitle.setGravity(Gravity.CENTER);
            empty.addView(emptyTitle);
            ui.gap(empty, 6);
            TextView hint = text(L10n.tr("远程桌面与 SSH 主机统一保存在这里，支持一键直连、跳板机与持久化终端。"), 13, false);
            hint.setTextColor(ui.secondary);
            hint.setGravity(Gravity.CENTER);
            empty.addView(hint);
            ui.gap(empty, 16);
            LinearLayout btnRow = row();
            btnRow.setGravity(Gravity.CENTER);
            TextView cta = LiquidGlass.primaryButton(this, L10n.tr("远程连接"), true, () -> selectHomeTab(1));
            btnRow.addView(cta, ui.size(126, LiquidGlass.H_MD));
            TextView addSshCta = LiquidGlass.secondaryButton(this, L10n.tr("+ SSH 主机"), true,
                    () -> new SshHostEditorDialog(this, null, "", "", rec -> renderRecentConnections()).show());
            LinearLayout.LayoutParams sLp = ui.size(126, LiquidGlass.H_MD);
            sLp.setMarginStart(dp(10));
            btnRow.addView(addSshCta, sLp);
            empty.addView(btnRow);
            LinearLayout.LayoutParams ep = ui.size(-1, -2);
            ep.topMargin = dp(20);
            recentGrid.addView(empty, ep);
            return;
        }

        if (filtered.isEmpty() && filteredSsh.isEmpty()) {
            LinearLayout empty = column();
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.setPadding(dp(20), dp(40), dp(20), dp(40));
            empty.addView(ui.icon("search", ui.mutedIcon), ui.size(28, 28));
            ui.gap(empty, 10);
            TextView msg = text(L10n.tr("没有匹配的设备或 SSH 主机"), 14, false);
            msg.setTextColor(ui.secondary);
            empty.addView(msg);
            ui.gap(empty, 12);
            TextView reset = LiquidGlass.secondaryButton(this, L10n.tr("重置筛选"), true, () -> {
                homeFilterMode = "all";
                homeSearchQuery = "";
                if (devicesSearchInput != null) devicesSearchInput.setText("");
                else renderRecentConnections();
            });
            empty.addView(reset, ui.size(120, LiquidGlass.H_MD));
            recentGrid.addView(empty);
            return;
        }

        if (homeDeviceViewCards) {
            List<View> cards = new ArrayList<>();
            for (JSONObject item : filtered) cards.add(recentCard(item));
            for (SshHostStore.HostRecord h : filteredSsh) cards.add(sshHostCard(h));
            for (int i = 0; i < cards.size(); i += recentColumns) {
                LinearLayout line = row();
                line.setGravity(Gravity.TOP);
                recentGrid.addView(line);
                for (int j = i; j < i + recentColumns; j++) {
                    View card = j < cards.size() ? cards.get(j) : new View(this);
                    LinearLayout.LayoutParams cell = new LinearLayout.LayoutParams(0, -2, 1);
                    if (j > i) cell.setMarginStart(dp(12));
                    line.addView(card, cell);
                }
                ui.gap(recentGrid, 12);
            }
        } else {
            for (JSONObject item : filtered) {
                recentGrid.addView(compactDeviceRow(item, now));
                ui.gap(recentGrid, 10);
            }
            for (SshHostStore.HostRecord h : filteredSsh) {
                recentGrid.addView(compactSshHostRow(h));
                ui.gap(recentGrid, 10);
            }
        }
    }

    private View compactDeviceRow(JSONObject item, long now) {
        String id = item.optString("id");
        String platform = item.optString("platform");
        String title = RecentConnections.displayName(item);
        boolean fav = RecentConnections.isFavorite(item);
        boolean isLan = id.contains(":");
        boolean online = recentPresence.isOnline(id, now);
        boolean available = isLan || online;
        String server = serverKey();

        String platIcon = "macos".equals(platform) ? "laptop"
                : "linux".equals(platform) ? "terminal"
                : ("ios".equals(platform) || "android".equals(platform) || "harmonyos".equals(platform)) ? "phone"
                : "display";
        int[] platGrad = !available ? new int[]{0xFF1E2B3D, 0xFF141C29}
                : "windows".equals(platform) ? new int[]{0xFF0A639E, 0xFF083561}
                : "macos".equals(platform) ? new int[]{0xFF3B4F9E, 0xFF1C295C}
                : "linux".equals(platform) ? new int[]{0xFF1C6E75, 0xFF0F3845}
                : ("ios".equals(platform) || "android".equals(platform) || "harmonyos".equals(platform)) ? new int[]{0xFF0D7370, 0xFF083B42}
                : new int[]{0xFF1F4261, 0xFF0F2138};

        LinearLayout rowBox = row();
        rowBox.setPadding(dp(10), dp(10), dp(6), dp(10));
        ui.card(rowBox, LiquidGlass.R_LG);
        LiquidGlass.attachPressFeedback(rowBox, false);

        // 16:9 Mini Remote Screen Preview Thumbnail (falls back cleanly to platform gradient + OS icon)
        FrameLayout thumbBox = new FrameLayout(this);
        GradientDrawable thumbBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, platGrad);
        thumbBg.setCornerRadius(dp(9));
        thumbBox.setBackground(thumbBg);
        thumbBox.setClipToOutline(true);

        MobileUi.Icon fallbackIcon = ui.icon(platIcon, available ? 0xEBFFFFFF : 0x7AFFFFFF);
        thumbBox.addView(fallbackIcon, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));

        ImageView thumbImage = new ImageView(this);
        thumbImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumbImage.setVisibility(View.GONE);
        thumbImage.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (!available) {
            android.graphics.ColorMatrix cm = new android.graphics.ColorMatrix();
            cm.setSaturation(0.22f);
            thumbImage.setColorFilter(new android.graphics.ColorMatrixColorFilter(cm));
            thumbImage.setAlpha(0.62f);
        }
        thumbBox.addView(thumbImage, new FrameLayout.LayoutParams(-1, -1));

        View offlineScrim = new View(this);
        offlineScrim.setBackgroundColor(0x4D0A121F);
        offlineScrim.setVisibility(View.GONE);
        thumbBox.addView(offlineScrim, new FrameLayout.LayoutParams(-1, -1));

        // Tiny bottom-right OS emblem visible when a real desktop preview image is loaded
        FrameLayout cornerOsBadge = new FrameLayout(this);
        GradientDrawable cornerBg = new GradientDrawable();
        cornerBg.setCornerRadius(dp(4.5f));
        cornerBg.setColor(0x8C000000);
        cornerOsBadge.setBackground(cornerBg);
        cornerOsBadge.addView(ui.icon(platIcon, 0xF2FFFFFF), new FrameLayout.LayoutParams(dp(10), dp(10), Gravity.CENTER));
        cornerOsBadge.setVisibility(View.GONE);
        FrameLayout.LayoutParams cornerLp = new FrameLayout.LayoutParams(dp(17), dp(15), Gravity.BOTTOM | Gravity.END);
        cornerLp.rightMargin = dp(3);
        cornerLp.bottomMargin = dp(3);
        thumbBox.addView(cornerOsBadge, cornerLp);

        Runnable loadThumb = () -> {
            if (!thumbImage.isAttachedToWindow()) return;
            Object binding = new Object();
            thumbImage.setTag(binding);
            thumbImage.setImageDrawable(null);
            thumbImage.setVisibility(View.GONE);
            offlineScrim.setVisibility(View.GONE);
            cornerOsBadge.setVisibility(View.GONE);
            fallbackIcon.setVisibility(View.VISIBLE);
            previews.load(server, id, bitmap -> {
                if (thumbImage.getTag() != binding || !thumbImage.isAttachedToWindow()) {
                    if (bitmap != null) bitmap.recycle();
                    return;
                }
                if (bitmap != null) {
                    thumbImage.setImageBitmap(bitmap);
                    thumbImage.setVisibility(View.VISIBLE);
                    offlineScrim.setVisibility(available ? View.GONE : View.VISIBLE);
                    cornerOsBadge.setVisibility(View.VISIBLE);
                    fallbackIcon.setVisibility(View.GONE);
                }
            });
        };
        previewCards.add(loadThumb);
        thumbImage.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View view) { loadThumb.run(); }
            public void onViewDetachedFromWindow(View view) { thumbImage.setTag(null); }
        });
        if (thumbImage.isAttachedToWindow()) loadThumb.run();

        rowBox.addView(thumbBox, ui.size(76, 44));

        LinearLayout info = column();
        info.setPadding(dp(12), 0, dp(8), 0);
        LinearLayout titleLine = row();
        TextView nameTv = text(title, 15, true);
        nameTv.setSingleLine();
        nameTv.setEllipsize(TextUtils.TruncateAt.END);
        titleLine.addView(nameTv, new LinearLayout.LayoutParams(-2, -2));
        if (fav) {
            MobileUi.Icon star = ui.icon("star_filled", LiquidGlass.ACCENT_AMBER);
            LinearLayout.LayoutParams slp = ui.size(12, 12);
            slp.setMarginStart(dp(5));
            titleLine.addView(star, slp);
        }
        info.addView(titleLine);
        ui.gap(info, 3);

        LinearLayout subLine = row();
        Set<String> groups = RecentConnections.groups(item);
        String subStr = isLan ? id : formatId(id);
        if (!groups.isEmpty()) subStr += " · " + TextUtils.join(" / ", groups);
        TextView subTv = text(subStr, 11, false);
        LiquidGlass.applyMono(subTv, 11.5f, false);
        subTv.setTextColor(ui.secondary);
        subTv.setSingleLine();
        subTv.setEllipsize(TextUtils.TruncateAt.END);
        subLine.addView(subTv, new LinearLayout.LayoutParams(-2, -2));
        if (item.optBoolean("remember")) {
            View key = ui.icon("key", LiquidGlass.ACCENT_BLUE);
            LinearLayout.LayoutParams klp = ui.size(11, 11);
            klp.setMarginStart(dp(5));
            subLine.addView(key, klp);
        }
        info.addView(subLine);
        rowBox.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

        String availability = isLan ? "IP" : online ? L10n.tr("在线") : L10n.tr("离线");
        int accent = isLan ? LiquidGlass.ACCENT_BLUE : LiquidGlass.ACCENT_EMERALD;
        TextView presence = LiquidGlass.microBadge(this, availability,
                available ? LiquidGlass.withAlpha(accent, LiquidGlass.isLightTheme() ? 0.14f : 0.28f) : LiquidGlass.CHIP_SURFACE,
                available ? LiquidGlass.withAlpha(accent, 0.50f) : LiquidGlass.CARD_STROKE,
                available ? (LiquidGlass.isLightTheme() ? accent : LiquidGlass.INK_PRIMARY) : ui.secondary);
        rowBox.addView(presence, ui.size(-2, -2));

        // Direct 1-tap Terminal button right on the host row
        boolean hasSshCh = SshHostStore.get(this).fallbackForDevice(id) != null;
        int termAccent = hasSshCh ? LiquidGlass.ACCENT_CYAN : LiquidGlass.ACCENT_EMERALD;
        TextView termBtn = text(">_", 11, true);
        LiquidGlass.applyMono(termBtn, 11.5f, true);
        termBtn.setGravity(Gravity.CENTER);
        termBtn.setTextColor(termAccent);
        GradientDrawable termBg = new GradientDrawable();
        termBg.setCornerRadius(dp(8));
        termBg.setColor(LiquidGlass.withAlpha(termAccent, LiquidGlass.isLightTheme() ? 0.11f : 0.18f));
        termBg.setStroke(Math.max(1, dp(0.6f)), LiquidGlass.withAlpha(termAccent, 0.36f));
        termBtn.setBackground(termBg);
        termBtn.setContentDescription(L10n.tr("打开主机终端"));
        LiquidGlass.attachPressFeedback(termBtn, true);
        termBtn.setOnClickListener(v -> openSmartTerminalForDevice(id, title));
        LinearLayout.LayoutParams tlp = ui.size(34, 34);
        tlp.setMarginStart(dp(8));
        rowBox.addView(termBtn, tlp);

        ImageButton more = new ImageButton(this);
        more.setImageResource(R.drawable.ic_more_horizontal);
        more.setScaleType(ImageView.ScaleType.CENTER);
        more.setBackgroundColor(Color.TRANSPARENT);
        more.setColorFilter(ui.secondary);
        more.setContentDescription(L10n.tr("更多操作"));
        more.setOnClickListener(v -> showRecentActions(server, item));
        LinearLayout.LayoutParams mlp = ui.size(34, 38);
        mlp.setMarginStart(dp(6));
        rowBox.addView(more, mlp);

        rowBox.setClickable(true);
        rowBox.setFocusable(true);
        rowBox.setContentDescription(L10n.tr("连接 ") + title + "，" + availability);
        rowBox.setOnClickListener(v -> promptConnection(id));
        rowBox.setOnLongClickListener(v -> { showRecentActions(server, item); return true; });
        return rowBox;
    }

    private void confirmDeleteGroup(String server, String group) {
        new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.WARNING_AMBER)
                .setTitle(group)
                .setMessage(L10n.tr("组内设备和连接记录将保留。"))
                .setNegative(L10n.tr("取消"), null)
                .setDestructive(L10n.tr("删除分组"), () -> {
                    if (!server.equals(serverKey())) return;
                    if (!history.deleteGroup(server, group)) toast(L10n.tr("保存失败，请重试"));
                    renderRecentConnections();
                })
                .show();
    }
    private View recentCard(JSONObject item){
        if(item==null)return new View(this);String id=item.optString("id"),platform=item.optString("platform");
        boolean fav = RecentConnections.isFavorite(item);
        boolean isLan = id.contains(":");
        boolean online = recentPresence.isOnline(id, android.os.SystemClock.elapsedRealtime());
        boolean available = isLan || online;
        String availability = isLan ? "IP" : online ? L10n.tr("在线") : L10n.tr("离线");
        String platIcon = "macos".equals(platform) ? "laptop"
                : "linux".equals(platform) ? "terminal"
                : ("ios".equals(platform) || "android".equals(platform) || "harmonyos".equals(platform)) ? "phone"
                : "display";

        LinearLayout card=column();ui.card(card,LiquidGlass.R_LG);LiquidGlass.attachPressFeedback(card,false);
        FrameLayout preview=new FrameLayout(this){@Override protected void onMeasure(int w,int h){super.onMeasure(w,MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(w)*9/16,MeasureSpec.EXACTLY));}};
        int[] platGrad = !available ? new int[]{0xFF1E2B3D, 0xFF141C29}
                : platform.equals("windows") ? new int[]{0xFF0A639E, 0xFF083561}
                : platform.equals("macos") ? new int[]{0xFF3B4F9E, 0xFF1C295C}
                : platform.equals("linux") ? new int[]{0xFF1C6E75, 0xFF0F3845}
                : (platform.equals("ios") || platform.equals("android") || platform.equals("harmonyos")) ? new int[]{0xFF0D7370, 0xFF083B42}
                : new int[]{0xFF1F4261, 0xFF0F2138};
        preview.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, platGrad));

        LinearLayout placeholderCol = column();
        placeholderCol.setGravity(Gravity.CENTER);
        placeholderCol.addView(ui.icon(platIcon, available ? 0xEBFFFFFF : 0x7AFFFFFF), ui.size(22, 22));
        ui.gap(placeholderCol, 4);
        TextView label=text(platform.equals("windows")?"Windows":platform.equals("macos")?"macOS":platform.equals("linux")?"Linux":L10n.tr("远程电脑"),12,true);
        label.setGravity(Gravity.CENTER);label.setTextColor(available ? 0xD9FFFFFF : 0x73FFFFFF);
        placeholderCol.addView(label);
        preview.addView(placeholderCol, new FrameLayout.LayoutParams(-1, -1));
        card.addView(preview, ui.size(-1, 80));

        ImageView image=new ImageView(this);image.setScaleType(ImageView.ScaleType.CENTER_CROP);image.setVisibility(View.GONE);image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (!available) {
            android.graphics.ColorMatrix cm = new android.graphics.ColorMatrix();
            cm.setSaturation(0.22f);
            image.setColorFilter(new android.graphics.ColorMatrixColorFilter(cm));
            image.setAlpha(0.62f);
        }
        preview.addView(image,new FrameLayout.LayoutParams(-1,-1));

        View offlineScrim = new View(this);
        offlineScrim.setBackgroundColor(0x4D0A121F);
        offlineScrim.setVisibility(View.GONE);
        preview.addView(offlineScrim, new FrameLayout.LayoutParams(-1, -1));

        String server=serverKey();Runnable load=()->{if(!image.isAttachedToWindow())return;Object binding=new Object();image.setTag(binding);image.setImageDrawable(null);image.setVisibility(View.GONE);offlineScrim.setVisibility(View.GONE);placeholderCol.setVisibility(View.VISIBLE);
            previews.load(server,id,bitmap->{if(image.getTag()!=binding||!image.isAttachedToWindow()){if(bitmap!=null)bitmap.recycle();return;}if(bitmap!=null){image.setImageBitmap(bitmap);image.setVisibility(View.VISIBLE);offlineScrim.setVisibility(available ? View.GONE : View.VISIBLE);placeholderCol.setVisibility(View.GONE);}});};previewCards.add(load);image.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){public void onViewAttachedToWindow(View view){load.run();}public void onViewDetachedFromWindow(View view){image.setTag(null);}});if(image.isAttachedToWindow())load.run();

        // Top-left floating translucent glass status badge over preview
        LinearLayout statusPill = row();
        statusPill.setPadding(dp(7), 0, dp(7), 0);
        GradientDrawable statusBg = new GradientDrawable();
        statusBg.setCornerRadius(dp(999));
        statusBg.setColor(0x7A000000);
        statusBg.setStroke(Math.max(1, dp(0.5f)), 0x2EFFFFFF);
        statusPill.setBackground(statusBg);
        View dot = new View(this);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(isLan ? LiquidGlass.ACCENT_BLUE : online ? LiquidGlass.ACCENT_EMERALD : 0x73FFFFFF);
        dot.setBackground(dotBg);
        LinearLayout.LayoutParams dotLp = ui.size(6, 6);
        dotLp.setMarginEnd(dp(4));
        statusPill.addView(dot, dotLp);
        TextView statusTxt = text(availability, 10, true);
        LiquidGlass.applyMicro(statusTxt, 10f, false);
        statusTxt.setTextColor(available ? 0xF5FFFFFF : 0xB8FFFFFF);
        statusPill.addView(statusTxt);
        FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(-2, dp(20), Gravity.TOP | Gravity.START);
        pillLp.leftMargin = dp(8);
        pillLp.topMargin = dp(8);
        preview.addView(statusPill, pillLp);

        Runnable actions=()->showRecentActions(server,item);
        GradientDrawable capsule = LiquidGlass.secondaryGlassButtonDrawable(this, 999);
        capsule.setColor(0x660A0D16);
        ImageButton more = new ImageButton(this);
        more.setImageResource(R.drawable.ic_more_horizontal);
        more.setScaleType(ImageView.ScaleType.CENTER);
        more.setBackground(new InsetDrawable(capsule, dp(8), dp(12), dp(8), dp(12)));
        more.setPadding(0, 0, 0, 0);
        more.setColorFilter(0xF5FFFFFF);
        more.setContentDescription(L10n.tr("更多操作"));
        more.setOnClickListener(v -> actions.run());
        preview.addView(more, new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP | Gravity.END));

        String title=RecentConnections.displayName(item);
        LinearLayout caption=column();caption.setPadding(dp(10),dp(9),dp(10),dp(10));
        LinearLayout nameLine = row();
        TextView name=text(title,13,true);name.setSingleLine();name.setEllipsize(TextUtils.TruncateAt.END);
        nameLine.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        if (fav) {
            MobileUi.Icon star = ui.icon("star_filled", LiquidGlass.ACCENT_AMBER);
            LinearLayout.LayoutParams slp = ui.size(10, 10);
            slp.setMarginStart(dp(4));
            nameLine.addView(star, slp);
        }
        if (item.optBoolean("remember")) {
            View key = ui.icon("key", LiquidGlass.ACCENT_BLUE);
            key.setContentDescription(L10n.tr("已保存密码"));
            LinearLayout.LayoutParams keySize = ui.size(10, 10);
            keySize.setMarginStart(dp(4));
            nameLine.addView(key, keySize);
        }
        caption.addView(nameLine);ui.gap(caption,3);
        Set<String> groups=RecentConnections.groups(item);
        String detailText = isLan ? id : formatId(id);
        if (!groups.isEmpty()) detailText += " · " + TextUtils.join(" / ", groups);
        LinearLayout detailRow = row();
        TextView detail=text(detailText,11,false);LiquidGlass.applyMono(detail,10.5f,false);detail.setTextColor(ui.secondary);detail.setSingleLine();detail.setEllipsize(TextUtils.TruncateAt.END);
        detailRow.addView(detail, new LinearLayout.LayoutParams(0, -2, 1));
        boolean hasSshCh = SshHostStore.get(this).fallbackForDevice(id) != null;
        int termAccent = hasSshCh ? LiquidGlass.ACCENT_CYAN : LiquidGlass.ACCENT_EMERALD;
        TextView cardTermBtn = text(">_", 11, true);
        LiquidGlass.applyMono(cardTermBtn, 11f, true);
        cardTermBtn.setGravity(Gravity.CENTER);
        cardTermBtn.setPadding(dp(8), 0, dp(8), 0);
        cardTermBtn.setTextColor(termAccent);
        GradientDrawable cardTermBg = new GradientDrawable();
        cardTermBg.setCornerRadius(dp(6));
        cardTermBg.setColor(LiquidGlass.withAlpha(termAccent, 0.18f));
        cardTermBtn.setBackground(cardTermBg);
        cardTermBtn.setContentDescription(L10n.tr("打开主机终端"));
        cardTermBtn.setOnClickListener(v -> openSmartTerminalForDevice(id, title));
        LinearLayout.LayoutParams ctlp = ui.size(-2, 28);
        ctlp.setMarginStart(dp(6));
        detailRow.addView(cardTermBtn, ctlp);
        caption.addView(detailRow);
        card.addView(caption);
        boolean hasUsablePassword = RecentConnections.canUseSavedPassword(item);
        card.setContentDescription(L10n.tr("连接 ")+title+"，ID "+id+(hasUsablePassword?L10n.tr("，已保存密码"):"")+"，"+availability);card.setClickable(true);card.setFocusable(true);card.setOnClickListener(v->promptConnection(id));
        card.setOnLongClickListener(v->{actions.run();return true;});return card;
    }
    private TextView buildActiveTerminalPill() {
        TextView pill = text("", 12, true);
        LiquidGlass.applyMono(pill, 12f, true);
        pill.setTextColor(LiquidGlass.isLightTheme() ? 0xFF065F46 : LiquidGlass.ACCENT_EMERALD);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(14), 0, dp(14), 0);
        GradientDrawable termPillBg = new GradientDrawable();
        termPillBg.setCornerRadius(dp(999));
        termPillBg.setColor(LiquidGlass.isLightTheme() ? 0xE6ECFDF5 : 0xE60B221D);
        termPillBg.setStroke(Math.max(1, dp(0.9f)), LiquidGlass.withAlpha(LiquidGlass.ACCENT_EMERALD, 0.65f));
        pill.setBackground(termPillBg);
        pill.setVisibility(View.GONE);
        pill.setClickable(true);
        pill.setFocusable(true);
        LiquidGlass.attachPressFeedback(pill, true);
        pill.setOnClickListener(v -> ensureTerminalOverlay().show());
        return pill;
    }

    private void beginTerminalPickerGuard() {
        if (session != null && documentSession == null) {
            documentSession = session;
            terminalPickerGuardingSession = true;
            mainHandler.removeCallbacks(documentTimeout);
            mainHandler.postDelayed(documentTimeout, 5 * 60 * 1000);
        }
    }

    private void endTerminalPickerGuard() {
        if (terminalPickerGuardingSession) {
            terminalPickerGuardingSession = false;
            documentSession = null;
            mainHandler.removeCallbacks(documentTimeout);
        }
    }

    private UuTerminalOverlayView ensureTerminalOverlay() {
        if (terminalOverlay == null) {
            terminalOverlay = new UuTerminalOverlayView(this, new UuTerminalOverlayView.HostCallbacks() {
                public boolean isP2pAvailable() {
                    return ready && session != null && session.supportsRemoteTerminal() && !session.isViewOnly();
                }
                public boolean isTerminalOnlyP2p() {
                    return ready && session != null && terminalOnlySession;
                }
                public String getRemoteDeviceId() {
                    return connectedRemote != null ? connectedRemote : "";
                }
                public String getRemoteDeviceName() {
                    return !connectedHostName.isEmpty() ? connectedHostName : connectedRemote;
                }
                public void onUpgradeToDesktop() {
                    upgradeTerminalSessionToDesktop();
                }
                public void onP2pTabsEmpty() {
                    if (terminalOnlySession && session != null) {
                        end("");
                    }
                    if (UuSshNative.shared().activeTabCount() == 0) {
                        RemoteSessionService.releaseSsh(MainActivity.this);
                    }
                }
                public void onRestoreOrientation() {
                    updateWindowOrientation();
                }
                public void onEnsureSshKeepAlive() {
                    if (backgroundSession == null) {
                        RemoteSessionService.retainSsh(MainActivity.this);
                    }
                }
                public void onRequestUploadFile(String remoteDir, int tabId, Runnable onUploaded) {
                    pendingSftpUploadDir = remoteDir;
                    pendingSftpUploadTabId = tabId;
                    pendingSftpUploadDone = onUploaded;
                    pendingSftpUploadStaged = null;
                    beginTerminalPickerGuard();
                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("*/*");
                    try { startActivityForResult(intent, REQUEST_SFTP_UPLOAD); }
                    catch (Exception e) { endTerminalPickerGuard(); toast(L10n.tr("无法打开文件选择器")); }
                }
                public void onRequestUploadFileTracked(String remoteDir, int tabId,
                                                       java.util.function.BiConsumer<java.io.File, String> onStagedFileReady) {
                    pendingSftpUploadDir = remoteDir;
                    pendingSftpUploadTabId = tabId;
                    pendingSftpUploadDone = null;
                    pendingSftpUploadStaged = onStagedFileReady;
                    beginTerminalPickerGuard();
                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("*/*");
                    try { startActivityForResult(intent, REQUEST_SFTP_UPLOAD); }
                    catch (Exception e) {
                        endTerminalPickerGuard();
                        pendingSftpUploadStaged = null;
                        toast(L10n.tr("无法打开文件选择器"));
                    }
                }
                public void onShareDownloadedFile(java.io.File localFile) {
                    exportSftpDownloadedFile(localFile);
                }
                public void onDismissed() {
                    updateWindowOrientation();
                    refreshActiveTerminalBadge();
                    int activeTabs = UuSshNative.shared().activeTabCount();
                    if (terminalOnlySession && session != null && activeTabs == 0) {
                        end("");
                    }
                    if (activeTabs == 0) {
                        RemoteSessionService.releaseSsh(MainActivity.this);
                    }
                    renderRecentConnections();
                }
            });
        }
        return terminalOverlay;
    }

    private void refreshActiveTerminalBadge() {
        if (activeTerminalPill == null) return;
        int count = UuSshNative.shared().activeTabCount();
        if (count > 0) {
            activeTerminalPill.setText(">_ " + L10n.tr("返回终端") + " (" + count + ")");
            activeTerminalPill.setVisibility(View.VISIBLE);
        } else {
            activeTerminalPill.setVisibility(View.GONE);
        }
    }

    private void exportSftpDownloadedFile(java.io.File localFile) {
        if (localFile == null || !localFile.exists()) return;
        pendingSftpDownloadFile = localFile;
        beginTerminalPickerGuard();
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/octet-stream")
                .putExtra(Intent.EXTRA_TITLE, localFile.getName());
        try {
            startActivityForResult(intent, REQUEST_SFTP_DOWNLOAD);
        } catch (Exception e) {
            endTerminalPickerGuard();
            pendingSftpDownloadFile = null;
            toast(L10n.tr("此设备没有可用的文件选择器"));
        }
    }

    private void openSmartTerminalForDevice(String deviceId, String displayName) {
        SshHostStore.HostRecord sshCh = SshHostStore.get(this).fallbackForDevice(deviceId);
        // A2 Policy:
        // 1. If user explicitly marked "Prefer SSH" for this host, open SSH immediately.
        if (sshCh != null && sshCh.preferSsh) {
            ensureTerminalOverlay().openSshHost(sshCh);
            return;
        }
        // 2. If already connected via P2P to this exact host (non-view-only):
        if (ready && session != null && deviceId.equals(connectedRemote) && !session.isViewOnly()) {
            if (session.supportsRemoteTerminal()) {
                ensureTerminalOverlay().openP2pTerminal(displayName);
                return;
            }
            if (sshCh != null && sshCh.autoFallback) {
                ensureTerminalOverlay().openSshHost(sshCh);
                toast(L10n.tr("该主机未启用免 SSH 终端，已自动切换至 SSH 通道"));
                return;
            }
            new SshHostEditorDialog(this, sshCh, deviceId, displayName,
                    rec -> ensureTerminalOverlay().openSshHost(rec)).show();
            return;
        }
        // 2.5 Fast-path offline CrossDesk device directly to configured SSH fallback!
        if (!deviceId.contains(":")
                && !recentPresence.isOnline(deviceId, android.os.SystemClock.elapsedRealtime())
                && sshCh != null && sshCh.autoFallback) {
            ensureTerminalOverlay().openSshHost(sshCh);
            toast(L10n.tr("远端设备当前离线，已直连 SSH 备用通道"));
            return;
        }
        // 3. Default: launch headless (terminal-only) P2P connection without video screen.
        if (session != null) {
            if (sshCh != null) {
                ensureTerminalOverlay().openSshHost(sshCh);
                toast(L10n.tr("当前已有桌面会话，已通过 SSH 通道打开终端"));
            } else {
                new SshHostEditorDialog(this, null, deviceId, displayName,
                        rec -> ensureTerminalOverlay().openSshHost(rec)).show();
            }
            return;
        }
        promptConnection(deviceId, false, true);
    }

    private void upgradeTerminalSessionToDesktop() {
        if (!ready || session == null || !terminalOnlySession) return;
        terminalOnlySession = false;
        terminalOnlyDelivered = false;
        if (terminalOnlyProbeTimeout != null) {
            mainHandler.removeCallbacks(terminalOnlyProbeTimeout);
            terminalOnlyProbeTimeout = null;
        }
        sessionScreen();
        windowsUnlockChanged();
        restoreMicrophoneIfReady();
        if (!canUsePictureInPicture()) prepareBackgroundSession(true);
        if (videoSettings.supported && videoSettings.requestId == 0) updateVideoSettings(videoSettings.selection, 0);
    }

    private void openSessionRemoteTerminal() {
        UuTerminalOverlayView term = ensureTerminalOverlay();
        SshHostStore.HostRecord fallback = SshHostStore.get(this).fallbackForDevice(connectedRemote);
        if (fallback != null && fallback.preferSsh) {
            term.openSshHost(fallback);
            return;
        }
        if (ready && session != null && session.supportsRemoteTerminal() && !session.isViewOnly()) {
            if (term.resumeExistingP2pTab()) return;
            term.openP2pTerminal(!connectedHostName.isEmpty() ? connectedHostName : connectedRemote);
            return;
        }
        if (fallback != null) {
            term.openSshHost(fallback);
        } else {
            new SshHostEditorDialog(this, null, connectedRemote,
                    !connectedHostName.isEmpty() ? connectedHostName : connectedRemote,
                    term::openSshHost).show();
        }
    }

    private View compactSshHostRow(SshHostStore.HostRecord host) {
        LinearLayout rowBox = row();
        rowBox.setPadding(dp(10), dp(10), dp(6), dp(10));
        ui.card(rowBox, LiquidGlass.R_LG);
        LiquidGlass.attachPressFeedback(rowBox, false);

        FrameLayout badge = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF0A405C, 0xFF081F33});
        bg.setCornerRadius(dp(9));
        badge.setBackground(bg);
        TextView promptTv = text(">_", 15, true);
        LiquidGlass.applyMono(promptTv, 15f, true);
        promptTv.setTextColor(LiquidGlass.ACCENT_CYAN);
        badge.addView(promptTv, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        rowBox.addView(badge, ui.size(76, 44));

        LinearLayout info = column();
        info.setPadding(dp(12), 0, dp(8), 0);
        TextView nameTv = text(host.displayName() + (host.favorite ? " ★" : ""), 15, true);
        nameTv.setSingleLine();
        nameTv.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(nameTv);
        ui.gap(info, 3);
        TextView subTv = text(host.endpointSummary(), 11, false);
        LiquidGlass.applyMono(subTv, 11.5f, false);
        subTv.setTextColor(ui.secondary);
        subTv.setSingleLine();
        info.addView(subTv);
        rowBox.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

        boolean hasJump = host.jumpHostId != null && !host.jumpHostId.isEmpty();
        int accent = hasJump ? LiquidGlass.ACCENT_VIOLET : LiquidGlass.ACCENT_CYAN;
        TextView pill = LiquidGlass.microBadge(this, hasJump ? L10n.tr("跳板") : "SSH",
                LiquidGlass.withAlpha(accent, LiquidGlass.isLightTheme() ? 0.14f : 0.28f),
                LiquidGlass.withAlpha(accent, 0.50f),
                LiquidGlass.isLightTheme() ? accent : LiquidGlass.INK_PRIMARY);
        rowBox.addView(pill, ui.size(-2, -2));

        ImageButton more = new ImageButton(this);
        more.setImageResource(R.drawable.ic_more_horizontal);
        more.setContentDescription(L10n.tr("更多操作"));
        more.setScaleType(ImageView.ScaleType.CENTER);
        more.setBackgroundColor(Color.TRANSPARENT);
        more.setColorFilter(ui.secondary);
        more.setOnClickListener(v -> showSshHostActions(host));
        rowBox.addView(more, ui.size(34, 38));

        rowBox.setClickable(true);
        rowBox.setOnClickListener(v -> ensureTerminalOverlay().openSshHost(host));
        rowBox.setOnLongClickListener(v -> { showSshHostActions(host); return true; });
        return rowBox;
    }

    private View sshHostCard(SshHostStore.HostRecord host) {
        LinearLayout card = column();
        ui.card(card, LiquidGlass.R_LG);
        LiquidGlass.attachPressFeedback(card, false);
        FrameLayout banner = new FrameLayout(this) {
            @Override protected void onMeasure(int w, int h) {
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(w) * 9 / 16, MeasureSpec.EXACTLY));
            }
        };
        banner.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF0A405C, 0xFF081F33}));
        TextView pTv = text(">_", 22, true);
        LiquidGlass.applyMono(pTv, 22f, true);
        pTv.setTextColor(LiquidGlass.ACCENT_CYAN);
        banner.addView(pTv, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        boolean hasJump = host.jumpHostId != null && !host.jumpHostId.isEmpty();
        int badgeAccent = hasJump ? LiquidGlass.ACCENT_VIOLET : LiquidGlass.ACCENT_CYAN;
        TextView cardBadge = LiquidGlass.microBadge(this, hasJump ? L10n.tr("跳板") : "SSH",
                LiquidGlass.withAlpha(badgeAccent, 0.30f),
                LiquidGlass.withAlpha(badgeAccent, 0.55f),
                Color.WHITE);
        FrameLayout.LayoutParams cbLp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        cbLp.setMargins(dp(8), dp(8), 0, 0);
        banner.addView(cardBadge, cbLp);

        ImageButton cardMore = new ImageButton(this);
        cardMore.setImageResource(R.drawable.ic_more_horizontal);
        cardMore.setContentDescription(L10n.tr("更多操作"));
        cardMore.setScaleType(ImageView.ScaleType.CENTER);
        cardMore.setColorFilter(Color.WHITE);
        GradientDrawable cmBg = new GradientDrawable();
        cmBg.setCornerRadius(dp(999));
        cmBg.setColor(0x66000000);
        cardMore.setBackground(cmBg);
        cardMore.setOnClickListener(v -> showSshHostActions(host));
        FrameLayout.LayoutParams cmLp = new FrameLayout.LayoutParams(dp(30), dp(24), Gravity.TOP | Gravity.END);
        cmLp.setMargins(0, dp(6), dp(6), 0);
        banner.addView(cardMore, cmLp);

        card.addView(banner, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout meta = column();
        meta.setPadding(dp(10), dp(8), dp(10), dp(10));
        TextView n = text(host.displayName() + (host.favorite ? " ★" : ""), 13, true);
        n.setSingleLine();
        meta.addView(n);
        TextView sub = text(host.endpointSummary() + " · " + host.authBadge(), 11, false);
        LiquidGlass.applyMono(sub, 10.5f, false);
        sub.setTextColor(ui.secondary);
        sub.setSingleLine();
        meta.addView(sub);
        card.addView(meta);

        card.setOnClickListener(v -> ensureTerminalOverlay().openSshHost(host));
        card.setOnLongClickListener(v -> { showSshHostActions(host); return true; });
        return card;
    }

    private void showSshHostActions(SshHostStore.HostRecord host) {
        String[] labels = {L10n.tr("编辑配置"), L10n.tr(host.favorite ? "取消收藏" : "收藏主机"), L10n.tr("删除主机")};
        new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO)
                .setTitle(host.displayName())
                .setItems(labels, (d, idx) -> {
                    d.dismiss();
                    switch (idx) {
                        case 0 -> new SshHostEditorDialog(this, host, "", "", rec -> renderRecentConnections()).show();
                        case 1 -> { SshHostStore.get(this).toggleFavorite(host.id); renderRecentConnections(); }
                        case 2 -> new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.WARNING_AMBER)
                                .setTitle(L10n.tr("确认删除 SSH 主机？"))
                                .setMessage(L10n.format("将同时清除「{0}」在 KeyStore 中加密保存的凭据。", host.displayName()))
                                .setNegative(L10n.tr("取消"), null)
                                .setPositive(L10n.tr("确认删除"), () -> {
                                    SshHostStore.get(this).deleteHost(host.id);
                                    renderRecentConnections();
                                }).show();
                    }
                })
                .setNegative(L10n.tr("取消"), null)
                .show();
    }

    private void showRecentActions(String server, JSONObject item) {
        String id = item.optString("id");
        boolean fav = RecentConnections.isFavorite(item);
        String favAction = fav ? "取消收藏" : "收藏设备";
        List<String> actions = new ArrayList<>(Arrays.asList("仅观看", "管理 SSH 通道", favAction, "修改名称", "修改分组", "修改连接密码"));
        if (SHOW_WAKE_ON_LAN) actions.add(1, "远程开机");
        if (RecentConnections.supportsWindowsUnlock(item)) actions.add("修改锁屏密码");
        actions.add("设备专属设置");
        actions.add("分享连接信息");
        actions.add("删除记录");
        String[] labels = actions.stream().map(L10n::tr).toArray(String[]::new);
        new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO)
                .setTitle(RecentConnections.displayName(item))
                .setItems(labels, (dialog, index) -> {
                    dialog.dismiss();
                    switch (actions.get(index)) {
                        case "仅观看": promptConnection(id, true); break;
                        case "远程开机": showWake(server, id); break;
                        case "管理 SSH 通道": {
                            SshHostStore.HostRecord fb = SshHostStore.get(this).fallbackForDevice(id);
                            new SshHostEditorDialog(this, fb, id, RecentConnections.displayName(item),
                                    rec -> renderRecentConnections()).show();
                            break;
                        }
                        case "收藏设备": history.setFavorite(server, id, true); renderRecentConnections(); break;
                        case "取消收藏": history.setFavorite(server, id, false); renderRecentConnections(); break;
                        case "修改名称": editRecentDevice(server, item, false); break;
                        case "修改分组": editRecentDevice(server, item, true); break;
                        case "修改连接密码": editRecentPassword(server, item, false); break;
                        case "修改锁屏密码": editRecentPassword(server, item, true); break;
                        case "设备专属设置": controlsSettingsPage(item, true); break;
                        case "分享连接信息": showShareDeviceDialog(server, item); break;
                        case "删除记录": history.delete(server, id); renderRecentConnections(); break;
                    }
                })
                .setNegative(L10n.tr("取消"), null)
                .show();
    }
    private AlertDialog wakeDialog;
    private JSONObject wakeOffer;

    private void showWake(String server, String id) {
        if (!hasNetworkConsent()) { consent(() -> showWake(server, id)); return; }
        if (!foreground || !server.equals(serverKey())) return;
        JSONObject item = history.find(server, id);
        if (item == null) return;
        if (!id.contains(":")) ensureSignaling();
        LinearLayout fields = column();
        fields.setPadding(dp(22), dp(12), dp(22), dp(4));
        fields.addView(text(RecentConnections.displayName(item) + " · " + id, 14, true));
        EditText mac = field("MAC", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText ip = field("IPv4", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText proxy = field("ID", InputType.TYPE_CLASS_NUMBER);
        mac.setText(item.optString("wakeMac"));
        ip.setText(item.optString("wakeIp"));
        proxy.setText(item.optString("wakeProxy"));
        ui.gap(fields, 12);
        fields.addView(mac, ui.size(-1, 48));
        ui.gap(fields, 8);
        fields.addView(ip, ui.size(-1, 48));
        if (!id.contains(":")) {
            ui.gap(fields, 12);
            fields.addView(text(L10n.tr("唤醒代理 ID（留空则本地发送）"), 13, false));
            fields.addView(proxy, ui.size(-1, 48));
        }
        TextView status = text("", 14, false);
        fields.addView(status);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(fields);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(L10n.tr("远程开机"))
                .setView(scroll).setNegativeButton(L10n.tr("取消"), null)
                .setNeutralButton(L10n.tr("保存"), null)
                .setPositiveButton(L10n.tr("远程开机"), null).create();
        wakeDialog = dialog;
        dialog.setOnDismissListener(d -> { if (wakeDialog == dialog) wakeDialog = null; });
        dialog.show();
        class Request {
            long wakeToken;
            void busy(boolean value) {
                for (View input : new View[]{mac, ip, proxy, dialog.getButton(AlertDialog.BUTTON_POSITIVE),
                        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)}) input.setEnabled(!value);
            }
            void run(String action) {
                if (wakeDialog != dialog || !dialog.isShowing()) return;
                if (!foreground || !hasNetworkConsent() || !server.equals(serverKey())) { dialog.dismiss(); return; }
                if (!action.equals("poll")) wakeToken = android.os.SystemClock.elapsedRealtimeNanos();
                busy(true);
                JSONObject command = new JSONObject();
                try {
                    command.put("action", action).put("id", id).put("token", wakeToken)
                            .put("mac", mac.getText().toString().trim()).put("ip", ip.getText().toString().trim())
                            .put("proxy", proxy.getText().toString().trim())
                            .put("online", recentPresence.isOnline(id, android.os.SystemClock.elapsedRealtime()));
                } catch (org.json.JSONException ignored) { busy(false); return; }
                NativeSession.wake(signaling, mainHandler, command, result -> {
                    if (wakeDialog != dialog || !dialog.isShowing() || !foreground || !server.equals(serverKey())) return;
                    if (result.optLong("token", -1) != wakeToken) { dialog.dismiss(); return; }
                    if (result.optBoolean("saved")) {
                        history.wakeProfile(server, id, result, false);
                        if (action.equals("save")) { dialog.dismiss(); renderRecentConnections(); return; }
                        if (result.optBoolean("busy")) recentPresence.refreshAfterWake(id, android.os.SystemClock.elapsedRealtime());
                    }
                    status.setText(L10n.tr(result.optString("status")));
                    if (result.optBoolean("busy")) mainHandler.postDelayed(() -> run("poll"), 1000);
                    else busy(false);
                });
            }
        }
        Request request = new Request();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> request.run("start"));
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> request.run("save"));
    }
    private void editRecentPassword(String server, JSONObject item, boolean lock) {
        String id = item.optString("id");
        LinearLayout fields = column();
        fields.setPadding(dp(22), dp(12), dp(22), dp(4));
        fields.addView(text(RecentConnections.displayName(item) + " · " + id, 13, false));
        ui.gap(fields, 12);
        EditText password = field(lock ? L10n.tr("Windows 账号密码") : L10n.tr("访问密码"),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setSaveEnabled(false);
        fields.addView(password, ui.size(-1, 48));
        CheckBox blank = blankAccountOption(password);
        if (lock && "windows".equals(item.optString("platform"))) fields.addView(blank);
        ui.gap(fields, 8);
        String hint = lock ? (item.optBoolean("remember") ? L10n.tr("保存在本机，供解锁此设备上的账号时使用。")
                : L10n.tr("下次连接时请勾选「保存密码」，才能使用锁屏密码。"))
                : (id.contains(":") ? L10n.tr("访问密码必须为 6 位英文字母或数字，区分大小写。")
                : L10n.tr("请输入 1–6 位英文字母或数字密码"));
        fields.addView(text(hint, 13, false));
        final Dialog[] dlgRef = new Dialog[1];
        dlgRef[0] = new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO)
                .setTitle(lock ? L10n.tr("修改锁屏密码") : L10n.tr("修改连接密码"))
                .setView(fields)
                .setSecure(true)
                .setPositiveAutoDismiss(false)
                .setNegative(L10n.tr("取消"), null)
                .setPositive(L10n.tr("保存"), () -> {
                    if (!server.equals(serverKey())) {
                        if (dlgRef[0] != null) dlgRef[0].dismiss();
                        return;
                    }
                    String error = history.editPassword(server, id, lock, password.getText().toString(), blank.isChecked());
                    if (!error.isEmpty()) { toast(error); return; }
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                    renderRecentConnections();
                })
                .setOnDismissListener(d -> password.setText(""))
                .show();
    }
    private CheckBox blankAccountOption(EditText password) {
        CheckBox blank = new CheckBox(this);
        blank.setText(L10n.tr("此账号未设置密码"));
        blank.setOnCheckedChangeListener((button, checked) -> {
            password.setEnabled(!checked);
            if (checked) password.setText("");
        });
        return blank;
    }
    private void editRecentDevice(String server, JSONObject item, boolean editGroups) {
        String id = item.optString("id");
        String title = RecentConnections.displayName(item);
        LinearLayout fields = column();
        TextView sub = text(editGroups ? title + " · ID " + id : "ID " + id, 12, false);
        sub.setTextColor(SECONDARY);
        LiquidGlass.setTabular(sub);
        fields.addView(sub);
        ui.gap(fields, 10);
        EditText input = field(editGroups ? L10n.tr("新建分组（可选）") : item.optString("name", id), InputType.TYPE_CLASS_TEXT);
        Set<String> selected = RecentConnections.groups(item);
        if (editGroups) {
            addGroupChoices(fields, input, selected, RecentConnections.availableGroups(history.list(server)));
        } else {
            input.setText(title);
            input.setSelectAllOnFocus(true);
        }
        fields.addView(input, ui.size(-1, LiquidGlass.H_LG));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(fields);
        new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO)
                .setTitle(editGroups ? L10n.tr("修改分组") : L10n.tr("修改名称"))
                .setView(scroll)
                .setNegative(L10n.tr("取消"), null)
                .setPositive(L10n.tr("保存"), () -> {
                    String value = input.getText().toString().trim();
                    if (editGroups) {
                        if (!value.isEmpty()) selected.add(value);
                        history.edit(server, id, null, selected);
                    } else {
                        history.edit(server, id, value, null);
                    }
                    renderRecentConnections();
                })
                .show();
    }
    private void addGroupChoices(LinearLayout fields, EditText input, Set<String> selected, Set<String> groups) {
        CheckBox ungrouped = new CheckBox(this);
        ungrouped.setText(L10n.tr("未分组"));
        ungrouped.setTextColor(INK);
        ungrouped.setButtonTintList(ColorStateList.valueOf(BLUE));
        fields.addView(ungrouped);
        Runnable updateUngrouped = () -> ungrouped.setChecked(selected.isEmpty() && input.getText().toString().trim().isEmpty());
        List<CheckBox> choices = new ArrayList<>();
        for (String group : groups) {
            CheckBox choice = new CheckBox(this);
            choice.setText(group);
            choice.setTextColor(INK);
            choice.setButtonTintList(ColorStateList.valueOf(BLUE));
            choice.setChecked(selected.contains(group));
            choice.setOnClickListener(v -> {
                if (choice.isChecked()) selected.add(group);
                else selected.remove(group);
                updateUngrouped.run();
            });
            fields.addView(choice);
            choices.add(choice);
        }
        ungrouped.setOnClickListener(v -> {
            selected.clear();
            for (CheckBox choice : choices) choice.setChecked(false);
            input.setText("");
            updateUngrouped.run();
        });
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { updateUngrouped.run(); }
            public void afterTextChanged(Editable s) {}
        });
        updateUngrouped.run();
    }
    private void promptConnection(String id){
        promptConnection(id, connectViewOnly, false);
    }
    private void promptConnection(String id, boolean viewOnly){
        promptConnection(id, viewOnly, false);
    }
    private void promptConnection(String id, boolean viewOnly, boolean terminalOnly){
        if (session != null || (passwordDialog != null && passwordDialog.isShowing()) ||
                (privacyDialog != null && privacyDialog.isShowing())) return;
        hideKeyboard();
        final String target = id.matches("[0-9]{9}") ? id : NativeSession.directEndpoint(id);
        if (target.isEmpty()) {
            if (remote != null) { remote.setError(L10n.tr("请输入设备 ID、IP 或域名")); remote.requestFocus(); }
            else toast(L10n.tr("请输入设备 ID、IP 或域名"));
            return;
        }
        if (remote != null && !target.equals(id())) remote.setText(formatId(target));
        if(!preferences.getBoolean("networkConsent",false)){consent(()->connectOrPrompt(target, viewOnly, terminalOnly));return;}connectOrPrompt(target, viewOnly, terminalOnly);
    }
    private void connectOrPrompt(String id, boolean viewOnly, boolean terminalOnly){
        String server = serverKey();
        JSONObject item = history.find(server, id);
        expectedHostKey = RecentConnections.fingerprint(item);
        String stored;
        try{stored=history.password(server,item);}catch(Exception error){passwordSheet(id,L10n.tr("已保存密码无法读取，请重新输入"),true,viewOnly,terminalOnly);return;}
        if(!stored.isEmpty()){rememberPassword=true;begin(id,stored,true,viewOnly,terminalOnly);return;}
        boolean remember = item != null && item.optBoolean("remember");
        String error = RecentConnections.canUseSavedPassword(item) ? L10n.tr("已保存的密码未能保留，请重新输入一次") : "";
        passwordSheet(id, error, remember, viewOnly, terminalOnly);
    }
    private void consent(Runnable accepted){
        if(privacyDialog!=null&&privacyDialog.isShowing())return;
        Dialog dialog=new PrivacyConsentDialog(this,ui,()->{
            preferences.edit().putBoolean("networkConsent",true).apply();appUpdates.setEnabled(foreground);renderSignaling();ensureSignaling();accepted.run();
        });
        privacyDialog=dialog;dialog.setOnDismissListener(d->{if(privacyDialog==dialog)privacyDialog=null;});dialog.show();
    }
    private void passwordSheet(String id,String error,boolean rememberDefault,boolean viewOnly){
        passwordSheet(id, error, rememberDefault, viewOnly, false);
    }
    private void passwordSheet(String id,String error,boolean rememberDefault,boolean viewOnly,boolean terminalOnly){
        Dialog dialog=new Dialog(this);passwordDialog=dialog;dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout sheet=column();sheet.setPadding(dp(22),dp(12),dp(22),dp(22));
        sheet.setBackground(LiquidGlass.auroraModalShell(this, LiquidGlass.AuroraPreset.BRAND_BLUE, LiquidGlass.R_2XL));
        sheet.setClipToOutline(true);
        View handle=new View(this);handle.setBackground(ui.background(LiquidGlass.isLightTheme()?0x330F172A:0x38FFFFFF,3));LinearLayout.LayoutParams hp=ui.size(36,4);hp.gravity=Gravity.CENTER;sheet.addView(handle,hp);ui.gap(sheet,18);
        LinearLayout header=row(),titles=column();titles.addView(text(L10n.tr(terminalOnly ? "连接免 SSH 远程终端" : "连接远程桌面"),20,true));ui.gap(titles,4);TextView subtitle=text(id.contains(":") ? id : L10n.format("对端 ID  {0}",id),13,false);subtitle.setTextColor(ui.secondary);LiquidGlass.setTabular(subtitle);titles.addView(subtitle);header.addView(titles,new LinearLayout.LayoutParams(0,-2,1));header.addView(ui.iconButton("close",L10n.tr("关闭"),dialog::dismiss),ui.size(36,36));sheet.addView(header);ui.gap(sheet,18);
        if(!error.isEmpty()&&!id.contains(":"))sheet.addView(ui.action(L10n.tr("复制最近故障信息"),ui.blue,()->copyDiagnostics(true)));
        LinearLayout passwordRow=row();passwordRow.setBackground(LiquidGlass.inputFieldDrawable(this,LiquidGlass.R_MD,false));
        EditText password=field(L10n.tr(id.contains(":") ? "IP 直连密码" : "访问密码"),InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);password.setBackgroundColor(Color.TRANSPARENT);
        password.setOnFocusChangeListener((v,focused)->passwordRow.setBackground(LiquidGlass.inputFieldDrawable(this,LiquidGlass.R_MD,focused)));
        passwordRow.addView(password,new LinearLayout.LayoutParams(0,dp(48),1));
        FrameLayout eyeBox=new FrameLayout(this);eyeBox.addView(ui.icon("eye",ui.secondary),new FrameLayout.LayoutParams(dp(20),dp(20),Gravity.CENTER));
        eyeBox.setContentDescription(L10n.tr("显示密码"));eyeBox.setClickable(true);eyeBox.setFocusable(true);
        eyeBox.setOnClickListener(v->{boolean hidden=password.getTransformationMethod()!=null;password.setTransformationMethod(hidden?null:PasswordTransformationMethod.getInstance());password.setSelection(password.length());});
        passwordRow.addView(eyeBox,ui.size(44,44));sheet.addView(passwordRow);ui.gap(sheet,16);
        LinearLayout save=row(),saveText=column();save.setPadding(dp(14),dp(12),dp(14),dp(12));ui.card(save,LiquidGlass.R_LG);
        saveText.addView(text(L10n.tr("保存密码"),14,true));ui.gap(saveText,3);TextView security=text(L10n.tr("密码将加密保存在本机 Android Keystore 中"),11,false);security.setTextColor(ui.secondary);saveText.addView(security);save.addView(saveText,new LinearLayout.LayoutParams(0,-2,1));
        LiquidGlass.GlassSwitch remember=new LiquidGlass.GlassSwitch(this);remember.setContentDescription(L10n.tr("保存密码"));save.addView(remember);sheet.addView(save);
        remember.setChecked(rememberDefault);
        ui.gap(sheet,18);TextView connect=ui.primary(L10n.tr(terminalOnly ? "打开终端" : "连接"),()->{
            if (!dialog.isShowing() || session != null) return;
            String secret=password.getText().toString();if(secret.isEmpty()||secret.length()>128||secret.contains("@")||(id.contains(":")&&!secret.matches("[a-zA-Z0-9]{6}"))){password.setError(L10n.tr("请输入有效访问密码"));return;}
            rememberPassword=remember.isChecked();password.setText("");dialog.dismiss();begin(id,secret,false,viewOnly,terminalOnly);
        });connect.setContentDescription(L10n.tr("确认连接"));sheet.addView(connect,ui.size(-1,LiquidGlass.H_LG));
        ScrollView scroll=new ScrollView(this);scroll.addView(sheet);
        @SuppressWarnings("deprecation") int resizeMode=WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        dialog.setContentView(scroll);Window window=dialog.getWindow();if(window!=null){window.setBackgroundDrawableResource(android.R.color.transparent);window.setSoftInputMode(resizeMode);window.setDimAmount(.56f);}dialog.show();sizePasswordDialog();password.requestFocus();if(!error.isEmpty())password.setError(error);
        dialog.setOnDismissListener(d->{password.setText("");if(passwordDialog==dialog)passwordDialog=null;});
    }
    private void sizePasswordDialog(){
        if(passwordDialog==null||passwordDialog.getWindow()==null)return;
        int width=getResources().getConfiguration().screenWidthDp;
        Window window=passwordDialog.getWindow();window.setLayout(width>=600?dp(Math.min(520,width-48)):-1,-2);
        window.setGravity(width>=600?Gravity.CENTER:Gravity.BOTTOM);
    }
    private String expectedHostKey = "";
    private void begin(String id,String secret,boolean saved,boolean viewOnly){
        begin(id, secret, saved, viewOnly, false);
    }
    private void begin(String id,String secret,boolean saved,boolean viewOnly,boolean terminalOnly){
        if (session != null) return;
        terminalOnlySession = terminalOnly;
        terminalOnlyDelivered = false;
        if (terminalOnlyProbeTimeout != null) {
            mainHandler.removeCallbacks(terminalOnlyProbeTimeout);
            terminalOnlyProbeTimeout = null;
        }
        videoWidth=videoHeight=0;enteredPictureInPicture=false;
        pictureInPicture.disconnect();updatePictureInPicture();
        remoteServiceAvailable=false;
        resetRemoteVersionCheck();
        sessionDefaults = defaultsForDevice(id);
        resetVideoSettings();
        previewCapture=previews.begin(serverKey(),id);previewCopying=false;previewAttempts=0;
        wakeOffer=null;
        connectedRemote=id;pendingPassword=rememberPassword?secret:"";ready=false;selectedDisplay=0;hostPlatform="";keyboardProfile="";mappedKeys.clear();mappedShortcuts.clear();remoteClipboard="";displays=new JSONArray();preferences.edit().putString("lastRemote",id).apply();
        if (!id.contains(":")) {
            ensureSignaling();
            if(signaling==null){pendingPassword="";terminalOnlySession=false;toast(L10n.tr("请先完成联网授权"));return;}
        }
        session=new NativeSession(this,host,port,id,secret,this);
        session.setMuted(sessionDefaults.getBoolean(MUTED, false));
        muted = session.isMuted();
        session.loadDisplayResolutions(displayResolutions);
        session.setViewOnly(!terminalOnly && viewOnly);
        session.windowsUnlockEnabled = rememberPassword;
        session.setUnlockForeground(foreground && resumed);
        session.expectedKey=expectedHostKey;session.savedCredential=saved;
        showProgress();
        session.start();
        if(signalState==1)session.connectAs(localIdentity);
    }
    private void showProgress(){
        Dialog dialog=new Dialog(this);dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);progressDialog=dialog;
        LinearLayout card=column();card.setBackground(LiquidGlass.auroraModalShell(this,LiquidGlass.AuroraPreset.BRAND_BLUE,LiquidGlass.R_2XL));card.setClipToOutline(true);card.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout body=column();body.setGravity(Gravity.CENTER);body.setPadding(dp(26),dp(24),dp(26),dp(20));
        ProgressBar spinner=new ProgressBar(this);spinner.setIndeterminateTintList(ColorStateList.valueOf(ui.blue));body.addView(spinner,ui.size(34,34));ui.gap(body,14);TextView title=text(L10n.tr("正在连接"),19,true);title.setGravity(Gravity.CENTER);body.addView(title);ui.gap(body,6);status=text(L10n.tr(connectedRemote.contains(":") ? "正在建立安全连接…" : "正在连接信令服务器…"),13,false);status.setGravity(Gravity.CENTER);status.setTextColor(ui.secondary);status.setMinHeight(dp(36));body.addView(status);card.addView(body,ui.size(-1,-2));
        LinearLayout foot=column();foot.setPadding(dp(18),0,dp(18),dp(18));foot.addView(LiquidGlass.destructiveButton(this,L10n.tr("取消连接"),false,()->end("")),ui.size(-1,LiquidGlass.H_LG));card.addView(foot,ui.size(-1,-2));
        dialog.setContentView(card);dialog.setCanceledOnTouchOutside(false);dialog.setOnCancelListener(d->end(""));Window w=dialog.getWindow();if(w!=null){w.setBackgroundDrawableResource(android.R.color.transparent);w.setDimAmount(.52f);}dialog.show();if(w!=null)w.setLayout(dp(300),-2);
    }
    @android.annotation.SuppressLint("SourceLockedOrientationActivity")
    private void applySessionOrientation() {
        if (onboardingLandscapeLock && !isInPictureInPictureMode()) {
            if (getRequestedOrientation() != ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            }
            return;
        }
        RemoteOrientation.apply(this, sessionDefaults, preferences, !isTablet() && !isInMultiWindowMode());
    }

    @android.annotation.SuppressLint("SourceLockedOrientationActivity")
    private void toggleSessionOrientation() {
        boolean currentlyLandscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        RemoteOrientation.setLocked(sessionDefaults, !currentlyLandscape);
        setRequestedOrientation(currentlyLandscape
                ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }

    private void sessionScreen(){
        if (uuSession != null) {
            uuSession.close();
            uuSession = null;
        }
        onboardingLandscapeLock = false;
        new UuPrefs(this).syncFromHostPreferences(sessionDefaults, preferences);
        installRoot("session",true);
        applySessionOrientation();
        UuSshNative.shared().bindRemoteSession(session, connectedRemote);
        String initialTitle = !connectedHostName.isEmpty() ? connectedHostName : connectedRemote;
        uuSession = new UuSessionRootView(this, session, initialTitle, hostPlatform, new UuSessionRootView.HostCallbacks() {
            @Override public void onRequestDisconnect() { confirmDisconnect(); }
            @Override public void onToggleRotateScreen() { toggleSessionOrientation(); }
            @Override public boolean isAutoRotateEnabled() {
                return RemoteOrientation.enabled(sessionDefaults, preferences);
            }
            @Override public void setAutoRotateEnabled(boolean enabled) {
                RemoteOrientation.setEnabled(MainActivity.this, sessionDefaults, enabled);
                applySessionOrientation();
            }
            @Override public void onSetOnboardingLandscapeLock(boolean lockLandscape) {
                onboardingLandscapeLock = lockLandscape;
                applySessionOrientation();
            }
            @Override public boolean isAudioMuted() { return session != null ? session.isMuted() : muted; }
            @Override public void onToggleAudioMute() {
                if (session == null) return;
                session.setMuted(!session.isMuted());
                muted = session.isMuted();
                sessionDefaults.edit().putBoolean(MUTED, muted).apply();
            }
            @Override public void onEnterPictureInPicture() { enterRemotePictureInPicture(); }
            @Override public void onToggleMicrophone() { MainActivity.this.toggleMicrophone(); }
            @Override public void onSelectDisplay(int index) {
                if (!ready || session == null || session.displayFixed) return;
                session.control(4, index);
                showDisplay(index);
            }
            @Override public void onSelectResolution(RemoteDisplayResolutions.Mode mode) {
                updateDisplayResolution(false, mode);
            }
            @Override public void onFollowScreen(boolean enabled) {
                updateDisplayResolution(enabled, null);
            }
            @Override public void onSelectDisplayScale(int percent) {
                if (!ready || session == null || session.isViewOnly() || !hasNetworkConsent()
                        || !session.privacyScreen.isUserDesktop() || session.privacyScreen.unlockNotice) return;
                sendDisplayResolution(displayResolutions.beginScale(selectedDisplay, percent, false));
            }
            @Override public boolean isAutoKeyboardEnabled() {
                return sessionDefaults != null && sessionDefaults.getBoolean(SessionControls.AUTO_KEYBOARD, false);
            }
            @Override public void setAutoKeyboardEnabled(boolean enabled) {
                if (sessionDefaults != null) {
                    sessionDefaults.edit().putBoolean(SessionControls.AUTO_KEYBOARD, enabled).apply();
                }
            }
            @Override public void onChangeVideoSetting(int field, int value) {
                if (field < 0 || field > 2) return;
                RemoteVideoSettings.Values old = MainActivity.this.videoSettings.selection;
                RemoteVideoSettings.Values requested = new RemoteVideoSettings.Values(
                        field == 0 ? value : old.quality,
                        field == 1 ? value : old.frameRate,
                        field == 2 ? value : old.preference);
                int saveFields = field == 0 ? RemoteVideoSettings.SAVE_QUALITY
                        : field == 1 ? RemoteVideoSettings.SAVE_FRAME_RATE : RemoteVideoSettings.SAVE_PREFERENCE;
                updateVideoSettings(requested, saveFields);
            }
            @Override public void onRetryVideoSettings() {
                if (videoSettings.failed) updateVideoSettings(videoSettings.lastRequested, videoSettings.lastSaveFields);
            }
            @Override public void onTogglePrivacyScreen() {
                if (ready && session != null) session.togglePrivacy();
            }
            @Override public boolean isClipboardSyncEnabled() {
                return ready && session != null && !session.isViewOnly() && session.clipboardSync.enabled();
            }
            @Override public void setClipboardSyncEnabled(boolean enabled) {
                if (!ready || session == null || session.isViewOnly()) return;
                if (enabled) updateClipboardFocus();
                session.clipboardSync.setEnabled(enabled);
                if (enabled == session.clipboardSync.enabled() && sessionDefaults != null) {
                    sessionDefaults.edit().putBoolean(CLIPBOARD_SYNC, enabled).apply();
                }
                if (uuSession != null) uuSession.onClipboardSyncChanged();
            }
            @Override public void onOpenManualClipboard() { MainActivity.this.clipboard(); }
            @Override public void onSyncSessionPrefsToHostDefaults(int controlMode, boolean nativeTouch,
                                                                   boolean virtualMouseVisible, int virtualMouseStyle,
                                                                   boolean invertWheel, int physicalMouseMode,
                                                                   int gameMouseSpeedPct) {
                if (sessionDefaults == null) return;
                sessionDefaults.edit()
                        .putInt(CONTROL_MODE, Math.max(0, Math.min(2, controlMode)))
                        .putBoolean("nativeTouch", controlMode == 0 && nativeTouch)
                        .putBoolean(VirtualMousePreference.KEY, virtualMouseVisible)
                        .putInt(VIRTUAL_MOUSE_STYLE, virtualMouseStyle == 1 ? 1 : 0)
                        .putBoolean(VirtualMousePreference.FIXED_POINTER_KEY, virtualMouseStyle == 1)
                        .putBoolean(VirtualMousePreference.FOLLOW_POINTER_KEY, false)
                        .putBoolean(VirtualMousePreference.INVERT_WHEEL_KEY, invertWheel)
                        .putInt(PHYSICAL_MOUSE_MODE, Math.max(0, Math.min(2, physicalMouseMode)))
                        .putInt(GAME_MOUSE_SPEED_PCT, Math.max(20, Math.min(300, gameMouseSpeedPct)))
                        .apply();
            }
            @Override public boolean isKeyboardMappingCustom() { return !keyboardProfile.isEmpty(); }
            @Override public void onOpenKeyboardMapping() { openKeyboardMappingDialog(); }
            @Override public boolean onPreImeKeyEvent(KeyEvent event) { return forwardRemoteKey(event, true); }
            @Override public void onPhysicalKeyPrefsChanged(boolean rightCtrlToWin, boolean altCapsToTab) {
                physicalKeyboard.setRightCtrlAsWin(rightCtrlToWin);
                physicalKeyboard.setAltCapsAsAltTab(altCapsToTab);
            }
            @Override public void onPickPhotosAndVideos() { choosePhotosAndVideos(); }
            @Override public void onPickAnyFile() { chooseFile(); }
            @Override public void onSaveReceivedFile(java.io.File file) { saveSpecificReceivedFile(file); }
            @Override public void onOpenRemoteTerminal() { openSessionRemoteTerminal(); }
            @Override public void onToast(String message) { toast(message); }
            @Override public void onViewportLayoutChanged() {
                if (!pictureInPictureUi && !isInPictureInPictureMode()) updatePictureInPicture();
                scheduleDisplayFollow();
            }
            @Override public void onOverlayStateChanged() {
                updateClipboardFocus();
                syncKeyboardCapture();
                if (session != null && !session.isViewOnly()) scheduleDisplayFollow();
            }
        });
        uuSession.setSessionGestureExclusion(!isInMultiWindowMode() && !isInPictureInPictureMode());
        uuSession.onHostInfoChanged(initialTitle, hostPlatform, displays, selectedDisplay, remoteServiceAvailable);
        uuSession.onVideoSettingsChanged(videoSettings);
        uuSession.onDisplayResolutionsChanged(displayResolutions, selectedDisplay);
        if (videoWidth > 0 && videoHeight > 0) {
            uuSession.onRemoteVideoSize(videoWidth, videoHeight);
        }
        cursorChanged(session.cursorShape, session.cursorBitmap, true);
        root.addView(uuSession, new LinearLayout.LayoutParams(-1, -1));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        privacyChanged();
        uuSession.requestApplyInsets();
        pictureInPicture.connected();
        updatePictureInPicture();
        updateClipboardFocus();
        syncKeyboardCapture();
    }
    private void triggerPreferredDisconnectLock() {
        if (!ready || session == null) return;
        if (Boolean.FALSE.equals(session.lockOnDisconnect)) {
            session.requestDisconnectLock();
        } else if (session.lockOnDisconnect == null && !session.isViewOnly() && !session.otherControllersConnected) {
            session.lockWorkstation();
            mainHandler.postDelayed(() -> end(""), 180L);
        } else {
            end("");
        }
    }
    private void confirmDisconnect() {
        if (!ready || session == null || disconnectDialog != null) return;
        session.disconnectLockFailed = false;
        boolean prefLock = uuSession != null && new UuPrefs(this).lockOnDisconnect();
        boolean preferLockFirst = prefLock && !session.isViewOnly()
                && !Boolean.TRUE.equals(session.lockOnDisconnect) && !session.otherControllersConnected;
        LinearLayout body = ui.column();
        disconnectMessage = ui.text("", 14, false);
        disconnectMessage.setTextColor(ui.secondary);
        disconnectMessage.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(disconnectMessage);
        ui.gap(body, 16);
        disconnectAction = LiquidGlass.destructiveButton(this,
                L10n.tr(preferLockFirst ? "仅断开连接" : "断开连接"), false, () -> end(""));
        lockAction = preferLockFirst
                ? LiquidGlass.primaryButton(this, L10n.tr("锁屏并断开"), false, this::triggerPreferredDisconnectLock)
                : LiquidGlass.secondaryButton(this, L10n.tr("锁屏并断开"), false, this::triggerPreferredDisconnectLock);
        if (!preferLockFirst) lockAction.setTextColor(ui.blue);
        cancelDisconnect = LiquidGlass.secondaryButton(this, L10n.tr("取消"), false, () -> { if (disconnectDialog != null) disconnectDialog.dismiss(); });
        LinearLayout.LayoutParams lockLp = ui.size(-1, LiquidGlass.H_LG);
        lockLp.bottomMargin = dp(10);
        if (preferLockFirst) {
            body.addView(lockAction, lockLp);
            body.addView(disconnectAction, ui.size(-1, LiquidGlass.H_LG));
            ui.gap(body, 10);
        } else {
            body.addView(disconnectAction, ui.size(-1, LiquidGlass.H_LG));
            ui.gap(body, 10);
            body.addView(lockAction, lockLp);
        }
        body.addView(cancelDisconnect, ui.size(-1, LiquidGlass.H_LG));
        disconnectDialog = new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.WARNING_AMBER)
                .setTitle(L10n.tr("断开远程连接？"))
                .setView(body)
                .setOnDismissListener(d -> {
                    disconnectDialog = null;
                    disconnectMessage = lockAction = disconnectAction = cancelDisconnect = null;
                })
                .show();
        disconnectLockChanged();
    }
    @Override public void disconnectLockChanged() {
        if (disconnectDialog == null || session == null) return;
        boolean pending = session.lockPending();
        boolean prefLock = uuSession != null && new UuPrefs(this).lockOnDisconnect();
        boolean manual = !session.isViewOnly() && (Boolean.FALSE.equals(session.lockOnDisconnect)
                || (prefLock && session.lockOnDisconnect == null));
        disconnectMessage.setText(pending ? L10n.tr("正在请求锁屏…")
                : session.disconnectLockFailed ? L10n.tr("锁屏未成功，请手动锁屏后再断开连接。")
                : Boolean.TRUE.equals(session.lockOnDisconnect) ? L10n.tr("所有控制端断开后锁屏")
                : manual && session.otherControllersConnected ? L10n.tr("其他控制端正在使用此设备")
                : (prefLock && manual) ? L10n.tr("已开启“远程结束后锁屏”，断开前将锁定被控端")
                : L10n.tr("断开后将返回首页"));
        lockAction.setVisibility(manual ? View.VISIBLE : View.GONE);
        lockAction.setEnabled(!pending && !session.otherControllersConnected);
        lockAction.setAlpha(lockAction.isEnabled() ? 1f : .45f);
        disconnectAction.setEnabled(!pending);
        cancelDisconnect.setEnabled(!pending);
        disconnectAction.setAlpha(pending ? .45f : 1f);
        cancelDisconnect.setAlpha(pending ? .45f : 1f);
        disconnectDialog.setCancelable(!pending);
    }
    private void end(String reason){
        boolean wasHeadlessPending = terminalOnlySession && !terminalOnlyDelivered;
        String failedTargetId = connectedRemote;
        UuSshNative.shared().markP2pDisconnected(failedTargetId != null ? failedTargetId : "",
                reason != null ? reason : "");
        terminalOnlySession = false;
        terminalOnlyDelivered = false;
        if (terminalOnlyProbeTimeout != null) {
            mainHandler.removeCallbacks(terminalOnlyProbeTimeout);
            terminalOnlyProbeTimeout = null;
        }
        if (disconnectDialog != null) disconnectDialog.dismiss();
        releaseKeys();
        dismissWindowsUnlock();
        dismissPrivacyUnlockDialog();
        if (clipboardDialog != null) clipboardDialog.dismiss();
        if(backgroundSession!=null){BackgroundSession retained=backgroundSession;backgroundSession=null;retained.detach(this);retained.finish(reason);}
        boolean closeWindow=isInPictureInPictureMode();
        pictureInPicture.disconnect();updatePictureInPicture();
        if(controls!=null)controls.cancelMouseInput();if(video!=null)video.releaseMouse();
        if(uuSession!=null){uuSession.close();uuSession=null;}
        onboardingLandscapeLock=false;
        mainHandler.removeCallbacks(documentTimeout);documentSession=null;documentToSave=null;receivedFile=null;remoteServiceAvailable=false;
        resetRemoteVersionCheck();
        sessionDefaults = preferences;
        resetVideoSettings();
        previewCapture=null;previewCopying=false;
        if(progressDialog!=null){progressDialog.dismiss();progressDialog=null;}
        if(session!=null){session.close();session=null;}
        if(!foreground)stopSignaling();
        pendingPassword="";remoteClipboard="";connectedHostName="";hostPlatform="";displays=new JSONArray();ready=false;video=null;controls=null;getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if(closeWindow){finish();return;}
        if(themeChanged()&&!isFinishing()){
            pendingConnectionMessage=reason;
            recreateForTheme();
            return;
        }
        if (wasHeadlessPending && reason != null && !reason.isEmpty() && failedTargetId != null && !failedTargetId.isEmpty()) {
            SshHostStore.HostRecord fb = SshHostStore.get(this).fallbackForDevice(failedTargetId);
            if (fb != null && fb.autoFallback) {
                home("");
                ensureTerminalOverlay().openSshHost(fb);
                toast(L10n.tr("P2P 不可达，已自动切换至 SSH 通道"));
                restoreTemporaryShareServerIfNeeded();
                appUpdates.checkNow();
                return;
            }
        }
        restoreTemporaryShareServerIfNeeded();
        home(reason);
        appUpdates.checkNow();
    }
    private SharedPreferences defaultsForDevice(String id) {
        SharedPreferences profile = history.deviceProfile(serverKey(), id);
        return profile.getBoolean("enabled", false) ? profile : preferences;
    }

    private void showProfileSelector(LinearLayout content, JSONObject device) {
        JSONArray recent = history.list(serverKey());
        if (recent.length() == 0) return;
        LinearLayout section = section(content, L10n.tr("适用范围"), MobileUi.SETTINGS_CARD_RADIUS);
        String global = L10n.tr("全局默认设置");
        String label = device == null ? global : RecentConnections.displayName(device);
        section.addView(ui.action(label, ui.blue, () -> {
            List<String> labels = new ArrayList<>();
            List<JSONObject> devices = new ArrayList<>();
            labels.add(global);
            devices.add(null);
            for (int index = 0; index < recent.length(); index++) {
                JSONObject item = recent.optJSONObject(index);
                if (item == null || item.optString("id").isEmpty()) continue;
                String id = item.optString("id"), name = RecentConnections.displayName(item);
                labels.add(name.equals(id) ? id : name + " · " + id);
                devices.add(item);
            }
            new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO)
                    .setTitle(L10n.tr("适用范围"))
                    .setItems(labels.toArray(new String[0]), (dialog, index) -> {
                        dialog.dismiss();
                        controlsSettingsPage(devices.get(index), controlsReturnToDevices);
                    })
                    .setNegative(L10n.tr("取消"), null)
                    .show();
        }));
    }

    private void controlsSettingsPage(JSONObject device, boolean returnToDevices) {
        controlsReturnToDevices = returnToDevices;
        Runnable goBack = () -> openHomeTab(returnToDevices ? 0 : 2);
        String pageId = device == null ? "controls-settings" : "device-settings";
        LinearLayout content = formPage(pageId, L10n.tr("操控与画面"), goBack);
        showProfileSelector(content, device);
        if (device != null) {
            settingsDeviceId = device.optString("id");
            SharedPreferences profile = history.deviceProfile(serverKey(), settingsDeviceId);
            LinearLayout customCard = section(content, "", MobileUi.SETTINGS_CARD_RADIUS);
            LinearLayout customRow = row();
            customRow.setPadding(dp(16), dp(12), dp(16), dp(12));
            customRow.addView(text(L10n.tr("使用设备专属设置"), 15, false), new LinearLayout.LayoutParams(0, -2, 1));
            LiquidGlass.GlassSwitch custom = new LiquidGlass.GlassSwitch(this);
            custom.setContentDescription(L10n.tr("使用设备专属设置"));
            custom.setChecked(profile.getBoolean("enabled", false), false, false);
            customRow.addView(custom);
            customCard.addView(customRow);
            if (custom.isChecked()) sessionSettings(content, profile);
            custom.setOnCheckedChangeListener((button, enabled) -> {
                SharedPreferences.Editor edit = profile.edit().clear();
                if (enabled) {
                    edit.putBoolean("enabled", true);
                    RemoteOrientation.copyDefaults(preferences, edit);
                    SessionControls.copyOrbPlacement(preferences, edit);
                    for (String key : new String[]{VirtualMousePreference.KEY, VirtualMousePreference.INVERT_WHEEL_KEY,
                            SessionControls.SWAP_MAC_CTRL_CMD_KEY, SessionControls.AUTO_KEYBOARD,
                            "nativeTouch", MUTED, CLIPBOARD_SYNC}) {
                        if (preferences.contains(key)) edit.putBoolean(key, preferences.getBoolean(key, false));
                    }
                    edit.putInt(CONTROL_MODE, readControlMode(preferences));
                    edit.putInt(VIRTUAL_MOUSE_STYLE, readVirtualMouseStyle(preferences));
                    edit.putInt(PHYSICAL_MOUSE_MODE, readPhysicalMouseMode(preferences));
                    edit.putInt(GAME_MOUSE_SPEED_PCT, readGameMouseSpeedPct(preferences));
                    for (String key : new String[]{"videoPreference", RemoteVideoSettings.DEFAULT_QUALITY,
                            RemoteVideoSettings.DEFAULT_FRAME_RATE}) {
                        if (preferences.contains(key)) edit.putInt(key, preferences.getInt(key, 0));
                    }
                }
                edit.apply();
                controlsSettingsPage(device, returnToDevices);
            });
            return;
        }

        sessionSettings(content, preferences);
        LinearLayout background = section(content, "", MobileUi.SETTINGS_CARD_RADIUS);
        if (Build.VERSION.SDK_INT >= 30) {
            preferenceSwitch(background, L10n.tr("使用摄像头挖孔区域"), EDGE_VIDEO, false, checked -> {});
            ui.divider(background);
        }
        preferenceSwitch(background, L10n.tr("切换应用时进入画中画"), AUTO_PICTURE_IN_PICTURE, true,
                checked -> updatePictureInPicture());
        ui.gap(content, 20);
        LinearLayout hardwareKeys = section(content, L10n.tr("实体按键替代"), MobileUi.SETTINGS_CARD_RADIUS);
        preferenceSwitch(hardwareKeys, L10n.tr("右 Ctrl → 远端 Win"), RIGHT_CTRL_AS_WIN, true, checked -> {
            physicalKeyboard.setRightCtrlAsWin(checked);
            new UuPrefs(this).setRightCtrlToWin(checked);
        });
        ui.divider(hardwareKeys);
        preferenceSwitch(hardwareKeys, L10n.tr("Alt+Caps Lock → 远端 Alt+Tab"), ALT_CAPS_AS_ALT_TAB, true, checked -> {
            physicalKeyboard.setAltCapsAsAltTab(checked);
            new UuPrefs(this).setLeftAltCapsToTab(checked);
        });
        ui.divider(hardwareKeys);
        preferenceSwitch(hardwareKeys, L10n.tr("鼠标返回键 → 远端右键"), MOUSE_BACK_AS_RIGHT_CLICK, false,
                checked -> mouseBackAsRightClick = checked);
        footer(content, L10n.tr("仅在前台远控时替代应用收到的实体按键，不拦截系统保留键。本机 Caps Lock 状态仍可能改变。"));

        ui.gap(content, 20);
        SshHostStore sshStore = SshHostStore.get(this);
        LinearLayout termSection = section(content, L10n.tr("远程终端与 SSH"), MobileUi.SETTINGS_CARD_RADIUS);
        link(termSection, L10n.tr("默认终端 Shell"),
                SshHostStore.shellShortLabel(sshStore.getDefaultTerminalShell()),
                () -> showDefaultTerminalShellDialog(sshStore, () -> controlsSettingsPage(null, returnToDevices)));
        footer(content, L10n.tr("“自动优选”在连接 Windows 主机时自动优先启动 PowerShell 7 (pwsh)，未安装则回退 Windows PowerShell；Linux/macOS 保持系统默认 Shell。单台 SSH 主机可在编辑页单独覆盖。"));
    }

    private void showDefaultTerminalShellDialog(SshHostStore sshStore, Runnable onChanged) {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        sv.addView(box);
        Dialog[] holder = new Dialog[1];

        String current = sshStore.getDefaultTerminalShell();
        int curIdx = SshHostStore.shellPresetIndex(current);

        for (int i = 0; i < SshHostStore.SHELL_PRESET_VALUES.length; i++) {
            final int idx = i;
            String label = (idx == curIdx ? "✓ " : "") + L10n.tr(SshHostStore.SHELL_PRESET_LABELS[idx]);
            TextView btn = idx == curIdx
                    ? LiquidGlass.primaryButton(this, label, true, () -> {
                        if (holder[0] != null) holder[0].dismiss();
                    })
                    : LiquidGlass.secondaryButton(this, label, true, () -> {
                        sshStore.setDefaultTerminalShell(SshHostStore.SHELL_PRESET_VALUES[idx]);
                        toast(L10n.tr("默认 Shell 已更新"));
                        if (holder[0] != null) holder[0].dismiss();
                        if (onChanged != null) onChanged.run();
                    });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(38));
            if (i > 0) lp.topMargin = dp(6);
            box.addView(btn, lp);
        }

        EditText customInput = new EditText(this);
        customInput.setHint(L10n.tr("自定义命令（如 pwsh -NoProfile 或 /opt/homebrew/bin/fish -l）"));
        customInput.setTextColor(LiquidGlass.INK_PRIMARY);
        customInput.setHintTextColor(LiquidGlass.INK_SECONDARY);
        customInput.setSingleLine(true);
        customInput.setText(curIdx == SshHostStore.SHELL_CUSTOM_INDEX ? current : "");
        customInput.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(10));
        bg.setColor(LiquidGlass.INSET_CARD);
        bg.setStroke(Math.max(1, dp(0.75f)), LiquidGlass.CARD_STROKE);
        customInput.setBackground(bg);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-1, dp(42));
        ilp.topMargin = dp(10);
        box.addView(customInput, ilp);

        holder[0] = new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.BRAND_BLUE)
                .setTitle(L10n.tr("默认终端 Shell"))
                .setView(sv)
                .setNegative(L10n.tr("取消"), null)
                .setPositive(L10n.tr("应用自定义"), () -> {
                    String val = customInput.getText().toString().trim();
                    if (!val.isEmpty()) {
                        sshStore.setDefaultTerminalShell(val);
                        toast(L10n.tr("默认 Shell 已更新"));
                        if (onChanged != null) onChanged.run();
                    }
                })
                .show();
    }

    private void networkSettingsPage() {
        LinearLayout content = formPage("network-settings", L10n.tr("网络与服务器"), () -> openHomeTab(2));

        LinearLayout relay = section(content, L10n.tr("传输方式"), MobileUi.SETTINGS_CARD_RADIUS);
        preferenceSwitch(relay, L10n.tr("强制中继连接"), NativeSession.FORCE_RELAY_PREFERENCE, false, checked -> {});
        ui.gap(content, 16);

        // Multi-Server Saved List (4A) — 1-tap switch between Official and multiple self-hosted nodes
        LinearLayout serverListCard = section(content, L10n.tr("常用信令服务器（点选即切换）"), MobileUi.SETTINGS_CARD_RADIUS);
        boolean isOfficialActive = RemoteShareSupport.OFFICIAL_HOST.equalsIgnoreCase(host) && port == RemoteShareSupport.DEFAULT_SIGNAL_PORT;
        addServerListRow(serverListCard, L10n.tr("官方服务器（默认）"), "api.crossdesk.cn:9099", isOfficialActive,
                () -> applySignalServerEndpoint(RemoteShareSupport.OFFICIAL_HOST, RemoteShareSupport.DEFAULT_SIGNAL_PORT, true), null);

        List<RemoteShareSupport.SavedServer> savedServers = RemoteShareSupport.SavedServerStore.load(preferences, host, port);
        for (RemoteShareSupport.SavedServer srv : savedServers) {
            ui.divider(serverListCard);
            boolean active = srv.host.equalsIgnoreCase(host) && srv.port == port;
            addServerListRow(serverListCard, srv.name, srv.endpointKey(), active,
                    () -> applySignalServerEndpoint(srv.host, srv.port, true),
                    () -> new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.WARNING_AMBER)
                            .setTitle(L10n.tr("删除已保存服务器？"))
                            .setMessage(srv.name + " (" + srv.endpointKey() + ")")
                            .setNegative(L10n.tr("取消"), null)
                            .setDestructive(L10n.tr("删除"), () -> {
                                RemoteShareSupport.SavedServerStore.remove(preferences, srv.host, srv.port);
                                if (srv.host.equalsIgnoreCase(host) && srv.port == port) {
                                    applySignalServerEndpoint(RemoteShareSupport.OFFICIAL_HOST, RemoteShareSupport.DEFAULT_SIGNAL_PORT, false);
                                }
                                networkSettingsPage();
                            }).show());
        }
        ui.divider(serverListCard);
        serverListCard.addView(ui.action(L10n.tr("+ 添加自建服务器"), ui.blue, this::showAddSignalServerDialog));
        ui.gap(content, 16);

        LinearLayout proxyCard = section(content, L10n.tr("网络代理"), MobileUi.SETTINGS_CARD_RADIUS);
        LinearLayout form = column();
        form.setPaddingRelative(dp(16), dp(6), dp(16), dp(14));
        proxyCard.addView(form);

        int addressType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI;
        EditText proxy = serverField(form, R.id.network_proxy, L10n.tr("网络代理"), "proxy:8080", addressType);
        proxy.setText(preferences.getString(NativeSession.PROXY_PREFERENCE, ""));
        ui.gap(form, 6);
        TextView hint = text(L10n.tr("留空时直接连接。"), 12, false);
        hint.setTextColor(ui.secondary);
        form.addView(hint);

        LinearLayout proxyRow = row();
        proxyRow.setPadding(0, dp(10), 0, dp(6));
        proxyRow.addView(text(L10n.tr("远控数据也使用代理"), 14, false), new LinearLayout.LayoutParams(0, -2, 1));
        LiquidGlass.GlassSwitch sessionProxy = new LiquidGlass.GlassSwitch(this);
        sessionProxy.setId(R.id.session_proxy);
        sessionProxy.setContentDescription(L10n.tr("远控数据也使用代理"));
        sessionProxy.setChecked(preferences.getBoolean(NativeSession.SESSION_PROXY_PREFERENCE, false), false, false);
        proxyRow.addView(sessionProxy);
        form.addView(proxyRow);

        ui.divider(proxyCard);
        proxyCard.addView(ui.action(L10n.tr("保存代理配置"), ui.blue, () -> {
            if (!saveProxySettingsOnly(proxy, sessionProxy.isChecked())) return;
            hideKeyboard();
            toast(L10n.tr("代理配置已保存"));
        }));

        backAction = () -> {
            if (saveProxySettingsOnly(proxy, sessionProxy.isChecked())) {
                hideKeyboard();
                openHomeTab(2);
            }
        };

        ui.gap(content, 20);
        LinearLayout diag = section(content, L10n.tr("网络诊断"), MobileUi.SETTINGS_CARD_RADIUS);
        link(diag, L10n.tr("复制诊断 ID"), "", () -> copyDiagnostics(false));
        ui.divider(diag);
        link(diag, L10n.tr("复制最近故障信息"), "", () -> copyDiagnostics(true));
    }

    private void addServerListRow(LinearLayout parent, String title, String subtitle, boolean active,
                                  Runnable onSelect, Runnable onDelete) {
        LinearLayout r = row();
        r.setPadding(dp(16), dp(11), dp(12), dp(11));
        r.setMinimumHeight(dp(54));
        LinearLayout textCol = column();
        TextView t = text(title, 15, active);
        if (active) t.setTextColor(LiquidGlass.ACCENT_BLUE);
        textCol.addView(t);
        TextView sub = text(subtitle, 12, false);
        LiquidGlass.applyMono(sub, 12f, false);
        sub.setTextColor(ui.secondary);
        textCol.addView(sub);
        r.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1));
        if (active) {
            TextView chk = text("✓", 16, true);
            chk.setTextColor(LiquidGlass.ACCENT_BLUE);
            chk.setPadding(dp(8), 0, dp(8), 0);
            r.addView(chk);
        }
        if (onDelete != null) {
            TextView del = text(L10n.tr("删除"), 12, true);
            del.setTextColor(ui.red);
            del.setPadding(dp(10), dp(6), dp(6), dp(6));
            del.setOnClickListener(v -> onDelete.run());
            r.addView(del);
        }
        r.setClickable(true);
        r.setFocusable(true);
        LiquidGlass.attachPressFeedback(r, false);
        r.setOnClickListener(v -> onSelect.run());
        parent.addView(r, ui.size(-1, -2));
    }

    private void showAddSignalServerDialog() {
        LinearLayout box = column();
        EditText nameEt = new EditText(this);
        nameEt.setHint(L10n.tr("备注名称（可选，如 家庭节点）"));
        nameEt.setSingleLine(true);
        nameEt.setTextColor(LiquidGlass.INK_PRIMARY);
        nameEt.setHintTextColor(LiquidGlass.INK_TERTIARY);
        nameEt.setPadding(dp(12), dp(8), dp(12), dp(8));
        nameEt.setBackground(LiquidGlass.inputFieldDrawable(this, LiquidGlass.R_SM, false));
        box.addView(nameEt, ui.size(-1, 42));
        ui.gap(box, 10);

        EditText hostEt = new EditText(this);
        hostEt.setHint(L10n.tr("服务器地址（如 server.example.com）"));
        hostEt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        hostEt.setSingleLine(true);
        hostEt.setTextColor(LiquidGlass.INK_PRIMARY);
        hostEt.setHintTextColor(LiquidGlass.INK_TERTIARY);
        hostEt.setPadding(dp(12), dp(8), dp(12), dp(8));
        hostEt.setBackground(LiquidGlass.inputFieldDrawable(this, LiquidGlass.R_SM, false));
        box.addView(hostEt, ui.size(-1, 42));
        ui.gap(box, 10);

        EditText portEt = new EditText(this);
        portEt.setHint("9099");
        portEt.setText("9099");
        portEt.setInputType(InputType.TYPE_CLASS_NUMBER);
        portEt.setSingleLine(true);
        portEt.setTextColor(LiquidGlass.INK_PRIMARY);
        portEt.setHintTextColor(LiquidGlass.INK_TERTIARY);
        portEt.setPadding(dp(12), dp(8), dp(12), dp(8));
        portEt.setBackground(LiquidGlass.inputFieldDrawable(this, LiquidGlass.R_SM, false));
        box.addView(portEt, ui.size(-1, 42));

        new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.BRAND_BLUE)
                .setTitle(L10n.tr("添加自建信令服务器"))
                .setView(box)
                .setNegative(L10n.tr("取消"), null)
                .setPositive(L10n.tr("保存并切换"), () -> {
                    String h = hostEt.getText().toString().trim();
                    if (h.isEmpty() || h.length() > 253 || !h.matches("[A-Za-z0-9.-]+") || h.startsWith(".") || h.endsWith(".")) {
                        toast(L10n.tr("填写主机名或 IPv4 地址，不含协议和路径"));
                        return;
                    }
                    int p;
                    try { p = Integer.parseInt(portEt.getText().toString().trim()); }
                    catch (Exception e) { toast(L10n.tr("请输入 1–65535 范围内的端口")); return; }
                    if (p < 1 || p > 65535) { toast(L10n.tr("端口范围为 1–65535")); return; }
                    RemoteShareSupport.SavedServerStore.upsert(preferences, nameEt.getText().toString().trim(), h, p);
                    applySignalServerEndpoint(h, p, true);
                })
                .show();
    }

    private void applySignalServerEndpoint(String nextHost, int nextPort, boolean refreshPage) {
        if (session != null) { toast(L10n.tr("请先断开当前远控会话再切换服务器")); return; }
        host = nextHost;
        port = nextPort;
        preferences.edit().putString("host", host).putInt("port", port).apply();
        ensureSignaling();
        if (refreshPage) {
            toast(L10n.tr("已切换服务器：") + (RemoteShareSupport.OFFICIAL_HOST.equalsIgnoreCase(host) ? L10n.tr("官方服务器") : host + ":" + port));
            networkSettingsPage();
        }
    }

    private boolean saveProxySettingsOnly(EditText proxy, boolean full) {
        String normalized = NativeSession.normalizeProxy(proxy.getText().toString(), full);
        if (normalized == null) {
            proxy.setError(L10n.tr("请检查代理地址和账号设置。"));
            return false;
        }
        preferences.edit()
                .putString(NativeSession.PROXY_PREFERENCE, normalized)
                .putBoolean(NativeSession.SESSION_PROXY_PREFERENCE, full && !normalized.isEmpty()).apply();
        ensureSignaling();
        return true;
    }

    private void privacySecurityPage() {
        LinearLayout content = formPage("privacy-security", L10n.tr("隐私与安全"), () -> openHomeTab(2));
        LinearLayout privacy = section(content, L10n.tr("隐私与授权"), MobileUi.SETTINGS_CARD_RADIUS);
        link(privacy, L10n.tr("隐私与授权"), preferences.getBoolean("networkConsent", false) ? L10n.tr("已授权") : L10n.tr("未授权"), this::privacyPage);
        ui.divider(privacy);
        LinearLayout preview = row();
        preview.setPadding(dp(16), dp(10), dp(16), dp(10));
        preview.addView(text(L10n.tr("保存远程画面预览"), 15, false), new LinearLayout.LayoutParams(0, -2, 1));
        previewSwitch = new LiquidGlass.GlassSwitch(this);
        previewSwitch.setContentDescription(L10n.tr("保存远程画面预览"));
        preview.addView(previewSwitch);
        privacy.addView(preview);
        previewSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (updatingPreviewSwitch) return;
            if (checked) { renderPreviews(); confirmPreviewSaving(); }
            else previews.setEnabled(false);
        });
        ui.divider(privacy);
        clearPreviewsButton = ui.action(L10n.tr("清除预览图"), ui.red, this::confirmClearPreviews);
        clearPreviewsButton.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        clearPreviewsButton.setTypeface(Typeface.DEFAULT);
        clearPreviewsButton.setPadding(dp(16), 0, dp(16), 0);
        privacy.addView(clearPreviewsButton, ui.size(-1, 48));
        previewCleanupError = text("", 12, false);
        previewCleanupError.setTextColor(ui.red);
        previewCleanupError.setPadding(dp(16), dp(8), dp(16), dp(12));
        privacy.addView(previewCleanupError);
        renderPreviews();

        ui.gap(content, 20);
        LinearLayout trust = section(content, L10n.tr("安全配对"), MobileUi.SETTINGS_CARD_RADIUS);
        link(trust, L10n.tr("本机配对指纹"), "", this::showPairingInfo);
        footer(content, L10n.tr("本设备仅作为控制端使用，无访问密码。"));
    }

    private LiquidGlass.GlassSwitch addModeSwitch(LinearLayout section, String label, boolean checked) {
        LinearLayout r = row();
        r.setPadding(dp(4), dp(8), dp(4), dp(8));
        r.setMinimumHeight(dp(44));
        r.addView(text(label, 14, false), new LinearLayout.LayoutParams(0, -2, 1));
        LiquidGlass.GlassSwitch toggle = new LiquidGlass.GlassSwitch(this);
        toggle.setContentDescription(label);
        toggle.setChecked(checked, false, false);
        r.addView(toggle);
        section.addView(r, ui.size(-1, -2));
        return toggle;
    }

    private void addModeSwitch(LinearLayout section, String label, SharedPreferences defaults, String key, boolean defaultValue) {
        addModeSwitch(section, label, defaults.getBoolean(key, defaultValue))
                .setOnCheckedChangeListener((button, checked) -> defaults.edit().putBoolean(key, checked).apply());
    }

    private static String physicalMouseModeDescription(int mode) {
        return switch (mode) {
            case 1 -> L10n.tr("始终本地绘制光标，桌面办公零延迟");
            case 2 -> L10n.tr("始终锁定为相对鼠标，由被控端渲染画面内光标");
            default -> L10n.tr("桌面用主控端低延迟，进游戏自动锁定被控端");
        };
    }

    private static String virtualMouseStyleDescription(int style) {
        return style == 1
                ? L10n.tr("指针固定在视野中心，滑动虚拟鼠标直接平移画面")
                : L10n.tr("自由移动远程光标，光标到达边缘时平滑跟进画面");
    }

    private void sessionSettings(LinearLayout content, SharedPreferences defaults) {
        VirtualMousePreference virtualMousePreference = new VirtualMousePreference(defaults);
        LinearLayout mouse = section(content, L10n.tr("鼠标控制"), MobileUi.SETTINGS_CARD_RADIUS);
        mouse.setPadding(dp(14), dp(14), dp(14), dp(10));

        // 1. Unified 3-way Control Mode (屏幕触控 / 鼠标指针 / 游戏键鼠)
        int initControlMode = readControlMode(defaults);
        mouse.addView(text(L10n.tr("操控方式"), 13, false));
        ui.gap(mouse, 7);
        LinearLayout nativeTouchHolder = new LinearLayout(this);
        nativeTouchHolder.setOrientation(LinearLayout.VERTICAL);
        LiquidGlass.GlassSwitch nativeTouchSwitch = addModeSwitch(
                nativeTouchHolder, L10n.tr("原生多点触控直通"), defaults.getBoolean("nativeTouch", false));
        nativeTouchSwitch.setOnCheckedChangeListener((btn, checked) ->
                defaults.edit().putBoolean("nativeTouch", checked).apply());
        nativeTouchHolder.setVisibility(initControlMode == 0 ? View.VISIBLE : View.GONE);

        mouse.addView(segments(
                new String[]{L10n.tr("屏幕触控"), L10n.tr("鼠标指针"), L10n.tr("游戏键鼠")},
                initControlMode, true, index -> {
                    SharedPreferences.Editor ed = defaults.edit().putInt(CONTROL_MODE, index);
                    if (index != 0) {
                        ed.putBoolean("nativeTouch", false);
                        nativeTouchSwitch.setChecked(false, false, false);
                    }
                    ed.apply();
                    nativeTouchHolder.setVisibility(index == 0 ? View.VISIBLE : View.GONE);
                }));
        ui.gap(mouse, 6);
        TextView gestureHint = text(L10n.tr("单指轻点左击，滑动移动光标，长按后拖动。双指轻点右击，滑动滚动，捏合缩放。放大后三指平移画面。"), 12, false);
        gestureHint.setTextColor(SECONDARY);
        mouse.addView(gestureHint);
        mouse.addView(nativeTouchHolder, ui.size(-1, -2));

        // 2. External Physical Mouse Smart Mouse Mode + Game Mouse Speed
        ui.gap(mouse, 10);
        ui.divider(mouse);
        ui.gap(mouse, 10);
        int initPhysMode = readPhysicalMouseMode(defaults);
        mouse.addView(text(L10n.tr("外接鼠标模式"), 13, false));
        ui.gap(mouse, 7);
        TextView physDesc = text(physicalMouseModeDescription(initPhysMode), 12, false);
        physDesc.setTextColor(SECONDARY);
        mouse.addView(segments(
                new String[]{L10n.tr("智能鼠标"), L10n.tr("主控端"), L10n.tr("被控端")},
                initPhysMode, true, index -> {
                    defaults.edit().putInt(PHYSICAL_MOUSE_MODE, index).apply();
                    physDesc.setText(physicalMouseModeDescription(index));
                }));
        ui.gap(mouse, 6);
        mouse.addView(physDesc);

        ui.gap(mouse, 10);
        int initSpeed = readGameMouseSpeedPct(defaults);
        int initSpeedStep = Math.max(0, Math.min(28, Math.round((initSpeed - 20) / 10f)));
        int snappedSpeed = 20 + initSpeedStep * 10;
        LinearLayout speedHdr = row();
        speedHdr.addView(text(L10n.tr("游戏鼠标速度"), 13, false), new LinearLayout.LayoutParams(0, -2, 1));
        TextView speedVal = text(snappedSpeed + "%", 13, true);
        speedVal.setTextColor(ui.blue);
        speedVal.setFontFeatureSettings("tnum");
        speedHdr.addView(speedVal);
        mouse.addView(speedHdr, ui.size(-1, -2));
        android.widget.SeekBar speedBar = new android.widget.SeekBar(this);
        speedBar.setMax(28);
        speedBar.setProgress(initSpeedStep);
        speedBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar sb, int progress, boolean fromUser) {
                int pct = 20 + progress * 10;
                speedVal.setText(pct + "%");
                if (fromUser) defaults.edit().putInt(GAME_MOUSE_SPEED_PCT, pct).apply();
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar sb) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar sb) {}
        });
        mouse.addView(speedBar, ui.size(-1, -2));

        // 3. Virtual Mouse Visibility + Unified 2-way Virtual Mouse Interaction Style
        ui.gap(mouse, 8);
        ui.divider(mouse);
        ui.gap(mouse, 10);
        mouse.addView(text(L10n.tr("虚拟鼠标"), 13, false));
        ui.gap(mouse, 7);
        mouse.addView(segments(new String[]{L10n.tr("显示"), L10n.tr("隐藏")},
                virtualMousePreference.visible() ? 0 : 1, true,
                index -> virtualMousePreference.setVisible(index == 0)));
        ui.gap(mouse, 10);
        int initVmStyle = readVirtualMouseStyle(defaults);
        mouse.addView(text(L10n.tr("虚拟鼠标交互模式"), 13, false));
        ui.gap(mouse, 7);
        TextView vmStyleDesc = text(virtualMouseStyleDescription(initVmStyle), 12, false);
        vmStyleDesc.setTextColor(SECONDARY);
        mouse.addView(segments(
                new String[]{L10n.tr("自由光标"), L10n.tr("指针居中拖画面")},
                initVmStyle, true, index -> {
                    defaults.edit()
                            .putInt(VIRTUAL_MOUSE_STYLE, index)
                            .putBoolean(VirtualMousePreference.FIXED_POINTER_KEY, index == 1)
                            .putBoolean(VirtualMousePreference.FOLLOW_POINTER_KEY, false)
                            .apply();
                    vmStyleDesc.setText(virtualMouseStyleDescription(index));
                }));
        ui.gap(mouse, 6);
        mouse.addView(vmStyleDesc);

        ui.gap(mouse, 6);
        addModeSwitch(mouse, L10n.tr("翻转滚轮方向"), defaults, VirtualMousePreference.INVERT_WHEEL_KEY, false);

        LinearLayout keyboard = section(content, L10n.tr("键盘"), MobileUi.SETTINGS_CARD_RADIUS);
        keyboard.setPadding(dp(12), dp(12), dp(12), dp(12));
        addModeSwitch(keyboard, L10n.tr("点击输入框自动弹出键盘"), defaults, SessionControls.AUTO_KEYBOARD, false);
        LinearLayout clipboard = section(content, L10n.tr("剪贴板"), MobileUi.SETTINGS_CARD_RADIUS);
        clipboard.setPadding(dp(12), dp(12), dp(12), dp(12));
        LiquidGlass.GlassSwitch sync = clipboardSwitch(clipboard, defaults.getBoolean(CLIPBOARD_SYNC, true));
        sync.setOnCheckedChangeListener((button, checked) -> defaults.edit().putBoolean(CLIPBOARD_SYNC, checked).apply());
        LinearLayout picture = section(content, L10n.tr("画面偏好"), MobileUi.SETTINGS_CARD_RADIUS);
        picture.setPadding(dp(14), dp(14), dp(14), dp(14));
        RemoteVideoSettings videoDefaults = loadVideoDefaults(defaults);
        picture.addView(text(L10n.tr("偏好模式"), 13, false));
        ui.gap(picture, 7);
        picture.addView(segments(RemoteVideoSettings.preferences(), videoDefaults.selection.preference, true,
                index -> defaults.edit().putInt("videoPreference", index).apply()));
        ui.gap(picture, 14);
        picture.addView(text(L10n.tr("画面质量"), 13, false));
        ui.gap(picture, 7);
        String[] qualities = {L10n.tr("低"), L10n.tr("中"), L10n.tr("高")};
        int recommended = videoDefaults.recommendedQuality;
        qualities[recommended] = L10n.format("{0}（推荐）", qualities[recommended]);
        SegmentedControl qualityPicker = segments(qualities, videoDefaults.selection.quality, true,
                index -> defaults.edit().putInt(RemoteVideoSettings.DEFAULT_QUALITY, index).apply());
        TextView recommendedChoice = (TextView) qualityPicker.getChildAt(recommended);
        recommendedChoice.setSingleLine(false);
        recommendedChoice.setMaxLines(2);
        picture.addView(qualityPicker);
        ui.gap(picture, 14);
        picture.addView(text(L10n.tr("画面采集帧率"), 13, false));
        ui.gap(picture, 7);
        List<Integer> rates = Arrays.asList(30, 60, 120, 144);
        picture.addView(segments(new String[]{"30 fps", "60 fps", "120 fps", "144 fps"},
                rates.indexOf(videoDefaults.selection.frameRate), true,
                index -> defaults.edit().putInt(RemoteVideoSettings.DEFAULT_FRAME_RATE, rates.get(index)).apply()));
        ui.gap(content, 28);
        LinearLayout direction = section(content, L10n.tr("屏幕方向"), MobileUi.SETTINGS_CARD_RADIUS);
        LinearLayout dirRow = row();
        dirRow.setPadding(dp(16), dp(10), dp(16), dp(10));
        TextView dirLabel = text(L10n.tr("自动旋转屏幕"), 15, false);
        dirLabel.setTooltipText(L10n.tr("手机全屏会话中，开启后画面随手机旋转，不受系统方向锁定影响。关闭后锁定当前方向。"));
        dirRow.addView(dirLabel, new LinearLayout.LayoutParams(0, -2, 1));
        LiquidGlass.GlassSwitch autoRotate = new LiquidGlass.GlassSwitch(this);
        autoRotate.setContentDescription(L10n.tr("自动旋转屏幕"));
        autoRotate.setChecked(RemoteOrientation.enabled(defaults, preferences), false, false);
        autoRotate.setOnCheckedChangeListener((button, checked) ->
                RemoteOrientation.setEnabled(this, defaults, checked));
        dirRow.addView(autoRotate);
        direction.addView(dirRow, ui.size(-1, 48));
        ui.gap(content, 20);
    }

    private EditText serverField(LinearLayout parent, int id, String title, String hint, int inputType) {
        TextView label = text(title, 14, false);
        parent.addView(label);
        ui.gap(parent, 6);
        EditText input = field(hint, inputType);
        input.setId(id);
        label.setLabelFor(input.getId());
        input.setContentDescription(title);
        input.setPaddingRelative(dp(14), dp(8), dp(14), dp(8));
        input.setMinHeight(dp(48));
        parent.addView(input, ui.size(-1, -2));
        return input;
    }
    private void preferenceSwitch(LinearLayout card, String label, String preference, boolean defaultValue,
                                  java.util.function.Consumer<Boolean> update) {
        LinearLayout item = row();
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setPadding(dp(16), dp(10), dp(16), dp(10));
        item.addView(text(label, 15, false), new LinearLayout.LayoutParams(0, -2, 1));
        LiquidGlass.GlassSwitch toggle = new LiquidGlass.GlassSwitch(this);
        toggle.setContentDescription(label);
        toggle.setChecked(preferences.getBoolean(preference, defaultValue), false, false);
        toggle.setOnCheckedChangeListener((button, checked) -> {
            preferences.edit().putBoolean(preference, checked).apply();
            update.accept(checked);
        });
        item.addView(toggle);
        card.addView(item);
    }
    private void showPairingInfo(){
        NativeSession.pairingInfo(this,localIdentity,info->{
            if(isFinishing()||isDestroyed()||!page.equals("privacy-security"))return;
            if(info==null){toast(L10n.tr("安全存储不可用，请解锁设备后重试"));return;}
            TextView fingerprint=text(info.optString("fingerprint").replaceAll("(.{4})(?!$)","$1 "),13,false);
            fingerprint.setTypeface(LiquidGlass.monoMedium(this));fingerprint.setTextIsSelectable(true);
            fingerprint.setPadding(dp(14),dp(12),dp(14),dp(12));
            fingerprint.setBackground(LiquidGlass.insetCardDrawable(this,LiquidGlass.R_MD));
            new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO)
                .setTitle(L10n.tr("本机配对信息"))
                .setMessage(L10n.tr("将配对信息添加到被控端的可信设备列表，并核对指纹。"))
                .setView(fingerprint)
                .setNegative(L10n.tr("取消"), null)
                .setPositive(L10n.tr("复制配对信息"), () -> {
                    try{((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("CrossDesk",info.getString("pairing")));toast(L10n.tr("配对信息已复制。"));}
                    catch(Exception error){toast(L10n.tr("无法复制配对信息，请重试。"));}
                }).show();
        });
    }
    private void confirmPreviewSaving(){
        previewDialog = new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO)
                .setTitle(L10n.tr("保存远程画面预览？"))
                .setMessage(L10n.tr("预览可能包含远程电脑上的个人或工作信息。开启后，每次连接会自动将一张画面保存在本机并显示在最近连接中。你可以随时关闭并清除。"))
                .setNegative(L10n.tr("取消"), null)
                .setPositive(L10n.tr("开启保存"), () -> previews.setEnabled(true))
                .setOnDismissListener(d -> { previewDialog = null; renderPreviews(); })
                .show();
    }
    private void confirmClearPreviews(){
        previewDialog = new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.WARNING_AMBER)
                .setTitle(L10n.tr("清除预览图？"))
                .setMessage(L10n.tr("将删除本机保存的所有远程预览图，保留连接记录和密码。") + (previews.enabled() ? L10n.tr("后续连接仍会保存新的预览图。") : ""))
                .setNegative(L10n.tr("取消"), null)
                .setDestructive(L10n.tr("清除"), () -> previews.clear())
                .setOnDismissListener(d -> previewDialog = null)
                .show();
    }
    private void renderPreviews(){
        if(previews==null)return;
        if(!previews.enabled()||previews.cleaning)previewCapture=null;
        if(previewSwitch!=null){updatingPreviewSwitch=true;previewSwitch.setChecked(previews.enabled());previewSwitch.setEnabled(preferences.getBoolean("networkConsent",false)&&!previews.cleaning);updatingPreviewSwitch=false;}
        if(clearPreviewsButton!=null){clearPreviewsButton.setText(previews.cleaning?L10n.tr("正在清除…"):L10n.tr("清除预览图"));clearPreviewsButton.setEnabled(!previews.cleaning);}
        if(previewCleanupError!=null){previewCleanupError.setText(previews.cleanupError);previewCleanupError.setVisibility(previews.cleanupError.isEmpty()?View.GONE:View.VISIBLE);}
        for(Runnable card:previewCards)card.run();
    }
    private void capturePreviewIfNeeded(){
        if(!ready||(video==null&&uuSession==null)||previewCapture==null||previewCopying||!previews.current(previewCapture))return;
        if(!history.contains(serverKey(),connectedRemote)){previewCapture=null;return;}
        RemotePreviewStore.Capture capture=previewCapture;NativeSession source=session;previewCopying=true;
        java.util.function.Consumer<android.graphics.Bitmap> onCaptured = bitmap->{
            if(session!=source||previewCapture!=capture||!previews.current(capture)){if(bitmap!=null)bitmap.recycle();return;}
            previewCopying=false;
            if(bitmap!=null){previewCapture=null;previews.save(capture,bitmap);}
            else if(++previewAttempts>=3)previewCapture=null;
        };
        if(uuSession!=null)uuSession.capturePreview(onCaptured);
        else video.capturePreview(onCaptured);
    }
    private SegmentedControl segments(String[] titles,int selected,boolean enabled,java.util.function.IntConsumer changed){
        return new SegmentedControl(ui,titles,selected,enabled,changed);
    }
    private boolean saveNetworkSettings(boolean custom, EditText address, EditText number, EditText proxy, boolean full) {
        String name = "api.crossdesk.cn";
        int value = 9099;
        if (custom) {
            name = address.getText().toString().trim();
            if (name.length() > 253 || !name.matches("[A-Za-z0-9.-]+") || name.startsWith(".") || name.endsWith(".")) {
                address.setError(L10n.tr("填写主机名或 IPv4 地址，不含协议和路径"));
                return false;
            }
            try { value = Integer.parseInt(number.getText().toString()); }
            catch (NumberFormatException e) { number.setError(L10n.tr("请输入 1–65535 范围内的端口")); return false; }
            if (value < 1 || value > 65535) { number.setError(L10n.tr("端口范围为 1–65535")); return false; }
        }
        String normalized = NativeSession.normalizeProxy(proxy.getText().toString(), full);
        if (normalized == null) {
            proxy.setError(L10n.tr("请检查代理地址和账号设置。"));
            return false;
        }
        host = name;
        port = value;
        preferences.edit().putString("host", host).putInt("port", port)
                .putString(NativeSession.PROXY_PREFERENCE, normalized)
                .putBoolean(NativeSession.SESSION_PROXY_PREFERENCE, full && !normalized.isEmpty()).apply();
        ensureSignaling();
        return true;
    }
    private void announcements(){
        installRoot("announcements",false);LinearLayout bar=navigation(L10n.tr("通知公告"),()->home(""));
        bar.removeViewAt(bar.getChildCount()-1);announcementRefresh=ui.iconButton("refresh",L10n.tr("刷新公告"),announcementInbox::refresh);bar.addView(announcementRefresh,ui.size(44,44));
        announcementView=new AnnouncementView(ui,announcementInbox,null,this::announcementDetail,this::connectAnnouncements);
        root.addView(announcementView,new LinearLayout.LayoutParams(-1,0,1));announcementInbox.refresh();renderAnnouncements();
    }
    private void announcementDetail(AnnouncementInbox.Item item){
        installRoot("announcement-detail",false);navigation(L10n.tr("公告详情"),this::announcements);
        announcementView=new AnnouncementView(ui,announcementInbox,item,this::announcementDetail,this::connectAnnouncements);
        root.addView(announcementView,new LinearLayout.LayoutParams(-1,0,1));announcementInbox.markRead(item);
    }
    private void connectAnnouncements(){
        if(!preferences.getBoolean("networkConsent",false))consent(()->{ensureSignaling();renderAnnouncements();});
        else{stopSignaling();ensureSignaling();}
    }
    private void renderAnnouncements(){
        if(announcementBadge!=null){int unread=announcementInbox.unread;announcementBadge.setText(unread>99?"99+":String.valueOf(unread));announcementBadge.setVisibility(unread>0?View.VISIBLE:View.GONE);
            if(android.os.Build.VERSION.SDK_INT>=30)((View)announcementBadge.getParent()).setStateDescription(unread>0?L10n.format("{0} 条未读",unread):L10n.tr("无未读公告"));}
        if(announcementRefresh!=null){boolean enabled=announcementInbox.isConnected()&&!announcementInbox.loading;announcementRefresh.setEnabled(enabled);announcementRefresh.setAlpha(enabled?1:.4f);}
        if(announcementView!=null)announcementView.render();
    }
    @Override public void announcement(JSONObject message){
        if(!preferences.getBoolean("networkConsent",false)||signalState!=1)return;
        if("announcements_changed".equals(message.optString("type")))announcementInbox.catalogChanged(message.optBoolean("reset_pages"));else announcementInbox.receive(message);
    }
    @Override public void announcementFailed(String requestId){announcementInbox.failed(requestId);}
    private void privacyPage(){
        LinearLayout content=formPage("privacy",L10n.tr("隐私与授权"),this::privacySecurityPage);LinearLayout card=section(content,"");boolean consent=preferences.getBoolean("networkConsent",false);link(card,L10n.tr("授权状态"),consent?L10n.tr("已授权"):L10n.tr("未授权"),()->{});ui.divider(card);link(card,L10n.tr("隐私政策"),"",this::privacyPolicyPage);
        footer(content,L10n.tr("设备身份及选择保存的访问密码使用 Android Keystore 加密。连接记录仅保存在本机，不纳入设备备份。会话结束时清除应用内缓存的远端剪贴板文本。离开应用后通过画中画或连接通知保持会话，可在应用或通知中断开。"));
        if(consent)content.addView(LiquidGlass.destructiveButton(this,L10n.tr("撤回联网授权"),false,()->new LiquidGlass.GlassDialog(this,LiquidGlass.AuroraPreset.WARNING_AMBER).setTitle(L10n.tr("撤回联网授权？")).setMessage(L10n.tr("撤回后将停止远程连接、关闭画面预览保存并清除已有预览。连接记录和密码会保留，重新连接前需再次授权。")).setNegative(L10n.tr("取消"),null).setDestructive(L10n.tr("撤回"),()->{preferences.edit().putBoolean("networkConsent",false).apply();appUpdateInstaller.stop();appUpdates.setEnabled(false);previews.setEnabled(false);stopSignaling();announcementInbox.reset();privacyPage();}).show()),ui.size(-1,LiquidGlass.H_LG));else content.addView(ui.primary(L10n.tr("阅读并授权"),()->consent(this::privacyPage)),ui.size(-1,LiquidGlass.H_LG));
    }
    private void privacyPolicyPage(){
        installRoot("privacy-policy",false);navigation(L10n.tr("隐私政策"),this::privacyPage);
        root.addView(new PrivacyPolicyDocument(this).view(ui),new LinearLayout.LayoutParams(-1,0,1));
    }
    String applicationVersion(){
        try{return getPackageManager().getPackageInfo(getPackageName(),0).versionName;}catch(android.content.pm.PackageManager.NameNotFoundException error){return "";}
    }
    @SuppressWarnings("deprecation")
    long applicationVersionCode(){
        try{
            android.content.pm.PackageInfo info=getPackageManager().getPackageInfo(getPackageName(),0);
            return Build.VERSION.SDK_INT>=28?info.getLongVersionCode():info.versionCode;
        }catch(android.content.pm.PackageManager.NameNotFoundException error){return 0L;}
    }
    View updateDot(){return LiquidGlass.semanticDot(this,ui.red);}
    boolean hasNetworkConsent(){return preferences.getBoolean("networkConsent",false);}
    void checkAppUpdates(){
        appUpdateInstaller.resetFailure();
        if(hasNetworkConsent())appUpdates.checkNow();
        else consent(appUpdates::checkNow);
    }
    void downloadAppUpdate(){
        if(foreground&&hasNetworkConsent())appUpdateInstaller.start(appUpdates.updatePackage);
    }
    private void renderAppUpdates(){
        boolean available=appUpdates.updateAvailable();
        if(settingsUpdateDot!=null)settingsUpdateDot.setVisibility(available?View.VISIBLE:View.GONE);
        if(homeProfileTabDot!=null)homeProfileTabDot.setVisibility(available?View.VISIBLE:View.GONE);
        if(aboutUpdateDot!=null)aboutUpdateDot.setVisibility(available?View.VISIBLE:View.GONE);
        if(aboutUpdateLabel!=null)aboutUpdateLabel.setVisibility(available?View.VISIBLE:View.GONE);
        if(settingsUpdateButton!=null)settingsUpdateButton.setContentDescription(available?L10n.tr("设置，有新版本"):L10n.tr("设置"));
        if(aboutUpdateRow!=null)aboutUpdateRow.setContentDescription(available?L10n.tr("关于与更新，有新版本"):L10n.tr("关于与更新"));
        if(aboutPages!=null&&page.equals("about"))aboutPages.renderUpdates();
    }
    private AboutPages aboutPages(){
        if(aboutPages==null)aboutPages=new AboutPages(this,ui,()->openHomeTab(2),appUpdates,appUpdateInstaller);
        return aboutPages;
    }
    private void about(){ aboutPages().show(); }
    private void sendText(String value){sendTextEdit(0,value);}
    private boolean sendTextEdit(int count,String value){
        if(session==null)return false;
        String normalized = RemoteKeyboardInput.normalizeLineBreaks(value);
        if (RemoteKeyboardInput.isMultilineCommit(normalized)) {
            if (session.textEditMultiline(count, normalized, hostPlatform)) return true;
        } else if (session.textEdit(count,value)) {
            return true;
        }
        toast(L10n.tr("当前远端不支持直接输入此文本，请使用支持文本输入的被控端版本，或通过剪贴板发送"));return false;
    }
    private void sendKeyChord(int code, int... modifiers) {
        if (!ready || session == null) return;
        // Capture ownership on the input thread before queuing the chord on RTC.
        int[] addedModifiers = Arrays.stream(RemoteShortcuts.normalize(modifiers))
                .filter(modifier -> !physicalKeyboard.isHeld(modifier)).toArray();
        session.chord(code, addedModifiers, !physicalKeyboard.isHeld(code));
    }
    private void shortcut(int code){sendKeyChord(code, hostPlatform.equals("macos") ? 0x5B : 0x11);}
    private void selectDisplay() {
        if (!ready || session == null || session.displayFixed) return;
        NativeSession current = session;
        JSONArray outputs = displays;
        java.util.List<Integer> slots = new java.util.ArrayList<>();
        java.util.List<String> labels = new java.util.ArrayList<>();
        for (int i = 0; i < Math.min(outputs.length(), 32); ++i) {
            JSONObject output = outputs.optJSONObject(i);
            if (output == null) continue;
            if ("linux".equals(hostPlatform) && (output.optInt("right") <= output.optInt("left")
                    || output.optInt("bottom") <= output.optInt("top"))) continue;
            slots.add(i);
            labels.add((i + 1) + " · " + output.optString("name", L10n.tr("显示器")));
        }
        if (slots.isEmpty()) { toast(L10n.tr("等待远端屏幕信息")); return; }
        new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO)
                .setTitle(L10n.tr("显示器"))
                .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                    dialog.dismiss();
                    if (session != current || current.displayFixed || displays != outputs) return;
                    int slot = slots.get(which);
                    current.control(4, slot);
                    showDisplay(slot);
                })
                .setNegative(L10n.tr("取消"), null)
                .show();
    }
    private void showDisplay(int slot) {
        if (slot != selectedDisplay && video != null) video.resetViewport();
        if (session != null) session.cancelTextFocus();
        selectedDisplay = slot;
        if (controls != null) {
            controls.displayResolutions(displayResolutions, slot);
            controls.resetVideoStatistics();
        }
        if (uuSession != null) {
            uuSession.onHostInfoChanged(
                    !connectedHostName.isEmpty() ? connectedHostName : connectedRemote,
                    hostPlatform, displays, selectedDisplay, remoteServiceAvailable);
            uuSession.onDisplayResolutionsChanged(displayResolutions, selectedDisplay);
        }
    }
    private void secureAttention(){
        if(!ready||session==null||!hostPlatform.equals("windows"))return;
        if(!remoteServiceAvailable){controlFeedback(L10n.tr("请在远端启用 CrossDesk 系统服务后重试"));return;}
        session.secureAttention();
    }
    private void chooseFile(){
        if(!ready||session==null)return;
        openDocument(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true),null);
    }
    private void choosePhotosAndVideos(){
        if(!ready||session==null)return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"})
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        openDocument(intent, null);
    }
    private void saveReceivedFile(java.io.File file){
        if(session==null||file==null)return;
        if(!session.files.canSave(file)&&file!=receivedFile)return;
        openDocument(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,file.getName()),file);
    }
    private void saveSpecificReceivedFile(java.io.File targetFile){
        if(!ready||session==null||targetFile==null)return;
        openDocument(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,targetFile.getName()),targetFile);
    }
    private void openDocument(Intent intent,java.io.File toSave){
        if(!ready||session==null||documentSession!=null)return;
        documentSession=session;documentToSave=toSave;releaseKeys();
        if(uuSession!=null)uuSession.onPauseOrFocusLost();
        // 使用独立请求号，防止旧会话的迟到结果覆盖当前正在选择的文件。
        documentRequest=nextDocumentRequest++;
        if (nextDocumentRequest > 0xffff) nextDocumentRequest = 1000;
        pictureInPicture.choosingDocument(true);updatePictureInPicture();
        try{startActivityForResult(intent,documentRequest);mainHandler.postDelayed(documentTimeout,5*60*1000);}
        catch(android.content.ActivityNotFoundException error){documentSession=null;documentToSave=null;pictureInPicture.choosingDocument(false);updatePictureInPicture();controlFeedback(L10n.tr("此设备没有可用的文件选择器"));}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(appUpdateInstaller.onActivityResult(request,data))return;
        if (request == REQUEST_QR_GALLERY) {
            if (result == RESULT_OK && data != null && data.getData() != null) {
                Uri uri = data.getData();
                SFTP_IO.execute(() -> {
                    try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                        android.graphics.Bitmap bmp = in != null ? android.graphics.BitmapFactory.decodeStream(in) : null;
                        String decoded = RemoteShareSupport.decodeQrFromBitmap(bmp);
                        if (bmp != null) bmp.recycle();
                        mainHandler.post(() -> {
                            if (decoded == null || decoded.isEmpty()) {
                                toast(L10n.tr("图片中未识别到二维码"));
                            } else {
                                handleScannedQrText(decoded);
                            }
                        });
                    } catch (Exception e) {
                        mainHandler.post(() -> toast(L10n.tr("读取二维码图片失败")));
                    }
                });
            }
            return;
        }
        if (request == REQUEST_PEM_IMPORT) {
            endTerminalPickerGuard();
            java.util.function.Consumer<String> cb = pendingPemCallback;
            pendingPemCallback = null;
            if (result == RESULT_OK && data != null && isDocumentUri(data.getData()) && cb != null) {
                Uri uri = data.getData();
                SFTP_IO.execute(() -> {
                    try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                        if (in == null) {
                            mainHandler.post(() -> toast(L10n.tr("无法读取私钥文件")));
                            return;
                        }
                        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[4096];
                        int n;
                        int total = 0;
                        while ((n = in.read(buf)) > 0) {
                            total += n;
                            if (total > 65536) {
                                mainHandler.post(() -> toast(L10n.tr("私钥文件过大（超过 64 KB）")));
                                return;
                            }
                            baos.write(buf, 0, n);
                        }
                        String pem = new String(baos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8).trim();
                        if (!pem.contains("PRIVATE KEY")) {
                            mainHandler.post(() -> toast(L10n.tr("所选文件不是有效的 PEM 私钥")));
                            return;
                        }
                        mainHandler.post(() -> cb.accept(pem));
                    } catch (Exception e) {
                        mainHandler.post(() -> toast(L10n.tr("读取私钥失败: ") + e.getMessage()));
                    }
                });
            }
            return;
        }
        if (request == REQUEST_SFTP_DOWNLOAD) {
            endTerminalPickerGuard();
            java.io.File src = pendingSftpDownloadFile;
            pendingSftpDownloadFile = null;
            if (result == RESULT_OK && data != null && isDocumentUri(data.getData()) && src != null && src.exists()) {
                Uri destUri = data.getData();
                String fileName = src.getName();
                SFTP_IO.execute(() -> {
                    try (java.io.InputStream in = new java.io.FileInputStream(src);
                         java.io.OutputStream out = getContentResolver().openOutputStream(destUri)) {
                        if (out == null) throw new java.io.IOException(L10n.tr("无法打开目标文件"));
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        out.flush();
                        mainHandler.post(() -> toast(L10n.tr("已保存到本地: ") + fileName));
                    } catch (Exception e) {
                        mainHandler.post(() -> toast(L10n.tr("保存失败: ") + e.getMessage()));
                    }
                });
            }
            return;
        }
        if (request == REQUEST_SFTP_UPLOAD) {
            endTerminalPickerGuard();
            String dir = pendingSftpUploadDir;
            int tabId = pendingSftpUploadTabId;
            Runnable done = pendingSftpUploadDone;
            java.util.function.BiConsumer<java.io.File, String> stagedCb = pendingSftpUploadStaged;
            pendingSftpUploadDir = "";
            pendingSftpUploadTabId = 0;
            pendingSftpUploadDone = null;
            pendingSftpUploadStaged = null;
            if (result == RESULT_OK && data != null && isDocumentUri(data.getData()) && tabId > 0) {
                Uri uri = data.getData();
                SFTP_IO.execute(() -> {
                    java.io.File tmp = null;
                    boolean handedOff = false;
                    try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                        if (in == null) return;
                        String rawName = "upload_" + System.currentTimeMillis();
                        try (android.database.Cursor c = getContentResolver().query(uri, null, null, null, null)) {
                            if (c != null && c.moveToFirst()) {
                                int idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                                if (idx >= 0 && c.getString(idx) != null) rawName = c.getString(idx);
                            }
                        }
                        String safeName = new java.io.File(rawName).getName().replaceAll("[/\\\\\\x00]", "_").trim();
                        if (safeName.isEmpty() || ".".equals(safeName) || "..".equals(safeName)) {
                            safeName = "upload_" + System.currentTimeMillis();
                        }
                        java.io.File cacheRoot = getCacheDir().getCanonicalFile();
                        tmp = new java.io.File(cacheRoot, "sftp_up_" + System.currentTimeMillis() + "_" + safeName).getCanonicalFile();
                        if (!tmp.getPath().startsWith(cacheRoot.getPath() + java.io.File.separator)) {
                            throw new java.io.IOException(L10n.tr("非法文件名"));
                        }
                        try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                            byte[] buf = new byte[16384];
                            int n;
                            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        }
                        String remotePath = dir.endsWith("/") ? (dir + safeName) : (dir + "/" + safeName);
                        if (stagedCb != null) {
                            final java.io.File stagedFile = tmp;
                            handedOff = true;
                            mainHandler.post(() -> stagedCb.accept(stagedFile, remotePath));
                        } else {
                            String res = UuSshNative.shared().sftpUpload(tabId, tmp.getAbsolutePath(), remotePath);
                            mainHandler.post(() -> {
                                try {
                                    JSONObject j = new JSONObject(res);
                                    toast(j.optBoolean("ok") ? L10n.tr("已上传到远端") : (L10n.tr("上传失败: ") + j.optString("error")));
                                } catch (Exception ignored) {}
                                if (done != null) done.run();
                            });
                        }
                    } catch (Exception e) {
                        mainHandler.post(() -> toast(L10n.tr("上传失败: ") + e.getMessage()));
                    } finally {
                        if (!handedOff && tmp != null && tmp.exists()) {
                            //noinspection ResultOfMethodCallIgnored
                            tmp.delete();
                        }
                    }
                });
            }
            return;
        }
        if(documentSession==null||request!=documentRequest)return;
        NativeSession source=documentSession;java.io.File saved=documentToSave;
        documentSession=null;documentToSave=null;mainHandler.removeCallbacks(documentTimeout);
        pictureInPicture.choosingDocument(false);updatePictureInPicture();
        if(source!=session||!ready||result!=RESULT_OK||data==null)return;
        if(saved==null)source.sendFiles(pickedFiles(data));
        else if(isDocumentUri(data.getData()))source.saveFile(saved,data.getData());
    }
    static Set<Uri> pickedFiles(Intent data){
        Set<Uri> uris=new LinkedHashSet<>();
        ClipData clip=data.getClipData();
        if(clip!=null)for(int i=0;i<clip.getItemCount();i++){
            Uri uri=clip.getItemAt(i).getUri();
            if(isDocumentUri(uri))uris.add(uri);
        }
        // 单选提供者可能只返回 data，多选时也有提供者在两处返回同一个 URI。
        if(isDocumentUri(data.getData()))uris.add(data.getData());
        return uris;
    }
    private static boolean isDocumentUri(Uri uri){
        // 只接受系统文档提供者返回的授权 URI，避免读取或覆盖任意本地路径。
        return uri!=null&&"content".equals(uri.getScheme())&&!TextUtils.isEmpty(uri.getAuthority());
    }
    @Override public void fileBrowserChanged(JSONObject event) {
        if (ready && controls != null) controls.fileBrowserChanged(event);
    }
    @Override public void filesChanged(String feedback){
        if(!ready||session==null)return;
        if (controls != null) controls.filesChanged();
        if (uuSession != null) uuSession.onFilesChanged();
        if(!feedback.isEmpty())toast(feedback);
    }
    @Override public void fileTransfer(String name,double progress,boolean sending,java.io.File received){
        if(!ready)return;
        if(received!=null)receivedFile=received;
        if(uuSession!=null)uuSession.onFileTransfer(name,progress,sending,received);
    }
    @Override public void remoteFileBrowserEvent(JSONObject event){
        if(!ready)return;
        if(uuSession!=null)uuSession.onRemoteFileBrowserEvent(event);
    }
    @Override public void controlFeedback(String message){
        toast(message);
    }
    private void updateClipboardFocus() {
        if (session == null) return;
        boolean focused = hasWindowFocus() || (clipboardDialog != null &&
                clipboardDialog.isShowing() && clipboardDialog.getWindow().getDecorView().hasWindowFocus());
        session.clipboardSync.setFocused(focused && foreground && resumed && ready && hasNetworkConsent() &&
                "session".equals(page) && !pictureInPictureUi && !isInPictureInPictureMode() &&
                !session.isClosed() && !session.isViewOnly(), sessionDefaults.getBoolean(CLIPBOARD_SYNC, true));
    }

    private LiquidGlass.GlassSwitch clipboardSwitch(LinearLayout panel, boolean enabled) {
        LinearLayout syncRow = row();
        syncRow.setPadding(0, dp(4), 0, dp(4));
        syncRow.addView(text(L10n.tr("双向自动同步文本剪贴板"), 14, true), new LinearLayout.LayoutParams(0, -2, 1));
        LiquidGlass.GlassSwitch sync = new LiquidGlass.GlassSwitch(this);
        sync.setContentDescription(L10n.tr("双向自动同步文本剪贴板"));
        sync.setChecked(enabled, false, false);
        syncRow.addView(sync);
        panel.addView(syncRow, ui.size(-1, -2));
        TextView hint = text(L10n.tr("默认开启。返回前台时会发送新复制的文本。远端复制的文本会覆盖本机剪贴板。"), 12, false);
        hint.setTextColor(ui.secondary);
        panel.addView(hint);
        return sync;
    }

    private void clipboard() {
        NativeSession target = session;
        if (!ready || target == null || target.isViewOnly()) return;
        java.util.function.BooleanSupplier active = () -> ready && session == target && !target.isClosed() && !target.isViewOnly();
        LinearLayout panel = column();
        LiquidGlass.GlassSwitch sync = clipboardSwitch(panel, target.clipboardSync.enabled());
        sync.setOnCheckedChangeListener((button, checked) -> {
            if (!active.getAsBoolean()) return;
            if (checked) updateClipboardFocus();
            target.clipboardSync.setEnabled(checked);
            if (checked == target.clipboardSync.enabled() && sessionDefaults != null)
                sessionDefaults.edit().putBoolean(CLIPBOARD_SYNC, checked).apply();
            button.setChecked(target.clipboardSync.enabled(), false, false);
            if (controls != null) controls.refreshSessionControls();
            if (uuSession != null) uuSession.onClipboardSyncChanged();
        });
        ui.gap(panel, 10);
        EditText input = field(L10n.tr("要发送到远端的文本"),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setSingleLine(false);
        input.setMinLines(2);
        panel.addView(input, ui.size(-1, -2));
        ui.gap(panel, 10);
        TextView feedback = text("", 12, false);
        feedback.setTextColor(SECONDARY);
        feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout first = row(), second = row();
        panel.addView(first, ui.size(-1, -2));
        ui.gap(panel, 8);
        panel.addView(second, ui.size(-1, -2));
        ui.gap(panel, 8);
        panel.addView(feedback);
        clipboardAction(first, L10n.tr("从本机粘贴"), () -> {
            if (!active.getAsBoolean()) return;
            try {
                String value = ClipboardSync.text(getSystemService(ClipboardManager.class).getPrimaryClip());
                if (!value.isEmpty()) {
                    input.setText(value);
                    feedback.setText("");
                } else {
                    feedback.setText(L10n.tr("剪贴板中没有文本"));
                }
            } catch (SecurityException denied) {
                feedback.setText(L10n.tr("无法访问剪贴板，请重试。"));
            }
        });
        first.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1));
        clipboardAction(first, L10n.tr("发送文本"), () -> {
            if (!active.getAsBoolean()) return;
            target.sendClipboard(input.getText().toString(), error -> {
                if (active.getAsBoolean()) feedback.setText(error.isEmpty() ? L10n.tr("已发送，请在远端粘贴") : error);
            });
        });
        clipboardAction(second, L10n.tr("粘贴到远端"), () -> { if (active.getAsBoolean()) shortcut(86); });
        second.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1));
        clipboardAction(second, L10n.tr("复制到本机"), () -> {
            if (!active.getAsBoolean()) return;
            if (remoteClipboard.isEmpty()) { feedback.setText(L10n.tr("尚未收到远端文本")); return; }
            try {
                target.clipboardSync.copy(remoteClipboard);
                feedback.setText(L10n.tr("已复制远端文本"));
            } catch (SecurityException denied) {
                feedback.setText(L10n.tr("复制失败，请重试"));
            }
        });
        ScrollView scroll = new ScrollView(this);
        scroll.addView(panel);
        clipboardDialog = new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO)
                .setTitle(L10n.tr("剪贴板"))
                .setView(scroll)
                .setNegative(L10n.tr("关闭"), null)
                .setOnDismissListener(dialog -> {
                    if (clipboardDialog == dialog) clipboardDialog = null;
                    updateClipboardFocus();
                })
                .show();
        scroll.getViewTreeObserver().addOnWindowFocusChangeListener(focused -> updateClipboardFocus());
    }

    private void clipboardAction(LinearLayout row, String label, Runnable action) {
        TextView btn = LiquidGlass.secondaryButton(this, label, true, action);
        btn.setTextSize(13);
        row.addView(btn, new LinearLayout.LayoutParams(0, dp(40), 1));
    }
    void licenseDocument(String route,String title,String value,Runnable back){
        installRoot(route,false);navigation(title,back);
        // Bound each selectable accessibility node while keeping every character of long notices.
        java.util.List<String> chunks=new java.util.ArrayList<>();
        for(int start=0;start<value.length();){int end=Math.min(start+4000,value.length());if(end<value.length()){int newline=value.lastIndexOf('\n',end-1);if(newline>start)end=newline+1;else if(Character.isHighSurrogate(value.charAt(end-1)))end--;}chunks.add(value.substring(start,end));start=end;}
        ListView paragraphs=new ListView(this);paragraphs.setId(R.id.page_scroll);paragraphs.setBackgroundColor(Color.TRANSPARENT);paragraphs.setDivider(null);paragraphs.setClipToPadding(false);paragraphs.setPadding(dp(12),dp(8),dp(12),dp(16));
        paragraphs.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_list_item_1,chunks){
            @Override public View getView(int position,View reuse,ViewGroup parent){
                TextView item=(TextView)super.getView(position,reuse,parent);item.setTextColor(ui.ink);item.setTextSize(14);item.setAutoLinkMask(android.text.util.Linkify.WEB_URLS);item.setText(getItem(position));item.setTextIsSelectable(true);item.setLinksClickable(true);item.setLinkTextColor(ui.blue);item.setPadding(dp(14),dp(8),dp(14),dp(8));return item;
            }
        });root.addView(paragraphs,new LinearLayout.LayoutParams(-1,0,1));
    }
    private void ensureSignaling(){
        if(!foreground||!preferences.getBoolean("networkConsent",false))return;
        if(signaling!=null&&!signaling.isClosed()&&signalingServer.equals(serverKey())
                && signaling.proxyRemoteSession == preferences.getBoolean(NativeSession.SESSION_PROXY_PREFERENCE, false)
                && signaling.signalingProxy.equals(preferences.getString(NativeSession.PROXY_PREFERENCE, ""))) return;
        if(!announcementServer.equals(serverKey())){announcementInbox.reset();announcementServer=serverKey();}
        stopSignaling();signalState=0;signalError="";signalingServer=serverKey();
        signaling=new NativeSession(this,host,port,"","",this);
        renderSignaling();signaling.start();
    }
    private void stopSignaling(){
        mainHandler.removeCallbacks(presenceTick);recentPresence.setConnected(false,android.os.SystemClock.elapsedRealtime());
        announcementInbox.setConnected(false);
        if(signaling!=null)signaling.close();
        signaling=null;signalingServer="";localIdentity="";signalState=-1;signalError="";renderSignaling();
    }
    private void renderSignaling(){
        boolean consent=preferences.getBoolean("networkConsent",false);
        boolean connected=consent&&signalError.isEmpty()&&signalState==1;
        String label;int dotColor;
        if(!consent){label=L10n.tr("等待隐私授权");dotColor=ui.warning;}
        else if(!signalError.isEmpty()){label=signalError.contains("TLS")?L10n.tr("证书校验失败 · 点击重试"):L10n.tr("连接失败 · 点击重试");dotColor=ui.red;}
        else if(connected){label=L10n.tr("已连接服务器");dotColor=ui.green;}
        else if(signalState==7){label=L10n.tr("服务器升级中");dotColor=ui.warning;}
        else{label=signalState==0?L10n.tr("正在连接服务器…"):signalState==4?L10n.tr("正在重连服务器…"):L10n.tr("未连接服务器 · 点击重试");dotColor=ui.warning;}
        if(signalBadge!=null){
            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            dot.setColor(dotColor);
            int dSize = dp(7);
            dot.setBounds(0, 0, dSize, dSize);
            signalBadge.setCompoundDrawablesRelative(dot, null, null, null);
            signalBadge.setCompoundDrawablePadding(dp(7));
            signalBadge.setText(label);
            signalBadge.setTextColor(ui.ink);
            signalBadge.setBackground(LiquidGlass.statusPillDrawable(this, LiquidGlass.R_SM, dotColor));
            signalBadge.setContentDescription(signalError.isEmpty()?label:signalError+L10n.tr("，点击重试"));
        }
        if(identitySummary!=null)identitySummary.setText(!consent?L10n.tr("完成隐私授权后登记本机身份"):!localIdentity.isEmpty()?L10n.format("本机 ID  {0}",localIdentity):!signalError.isEmpty()?signalError:L10n.tr("正在获取本机 ID…"));
        if(profileLocalIdText!=null){
            if(!consent){
                profileLocalIdText.setText(L10n.tr("点击完成隐私授权以获取本机 ID"));
                LiquidGlass.applyHeadline(profileLocalIdText, 14f, false);
                profileLocalIdText.setTextColor(LiquidGlass.ACCENT_BLUE);
            }else if(localIdentity.isEmpty()){
                profileLocalIdText.setText(!signalError.isEmpty()?signalError:L10n.tr("正在获取本机 ID…"));
                LiquidGlass.applyHeadline(profileLocalIdText, 15f, false);
                profileLocalIdText.setTextColor(ui.secondary);
            }else{
                profileLocalIdText.setText(formatId(localIdentity));
                LiquidGlass.applyMono(profileLocalIdText, 22f, true);
                profileLocalIdText.setLetterSpacing(0.06f);
                profileLocalIdText.setTextColor(ui.ink);
            }
        }
        if(profileCopyButton!=null){
            profileCopyButton.setVisibility(consent && !localIdentity.isEmpty() ? View.VISIBLE : View.GONE);
        }
        if(profileNodeBadge!=null){
            boolean custom = !host.equals("api.crossdesk.cn") || port != 9099;
            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            dot.setColor(dotColor);
            int dSize = dp(6);
            dot.setBounds(0, 0, dSize, dSize);
            profileNodeBadge.setCompoundDrawablesRelative(dot, null, null, null);
            profileNodeBadge.setCompoundDrawablePadding(dp(6));
            profileNodeBadge.setText(custom ? host : L10n.tr("默认节点"));
            profileNodeBadge.setTextColor(ui.ink);
            profileNodeBadge.setBackground(LiquidGlass.statusPillDrawable(this, LiquidGlass.R_SM, dotColor));
        }
    }
    @Override public void signaling(int state,String deviceId){
        signalState=state;localIdentity=deviceId;signalError="";renderSignaling();
        if(state==1&&session!=null&&!ready)session.connectAs(deviceId);
        long now=android.os.SystemClock.elapsedRealtime();recentPresence.watch(history.list(serverKey()),now);
        recentPresence.setConnected(foreground&&preferences.getBoolean("networkConsent",false)&&state==1&&!deviceId.isEmpty(),now);
        mainHandler.removeCallbacks(presenceTick);if(recentPresence.isConnected())mainHandler.postDelayed(presenceTick,1000);
        if(preferences.getBoolean("networkConsent",false)){announcementInbox.configure(host,port,deviceId);announcementInbox.setConnected(state==1);}
        if (state == 1 && pendingShareConnect != null) {
            RemoteShareSupport.Payload pending = pendingShareConnect;
            pendingShareConnect = null;
            launchImportedSharePayload(pending);
        }
    }
    @Override public void presence(JSONObject message){recentPresence.receive(message,android.os.SystemClock.elapsedRealtime());}
    @Override public void status(String value){if(session!=null&&status!=null)status.setText(value);}
    @Override public void connected(){
        // Transport readiness can be reported again after ICE changes its selected path.
        // The first success consumes pendingPassword; a duplicate must not save it again.
        if(session==null||ready)return;ready=true;if(progressDialog!=null){progressDialog.dismiss();progressDialog=null;}
        try{history.save(serverKey(),connectedRemote,connectedRemote,hostPlatform,rememberPassword,pendingPassword,session.verifiedKey);}catch(Exception error){toast(L10n.tr("密码保存失败，本次连接仍可使用"));}pendingPassword="";
        history.wakeProfile(serverKey(), connectedRemote, wakeOffer, true);
        if (terminalOnlySession) {
            UuSshNative.shared().bindRemoteSession(session, connectedRemote);
            if (session.supportsRemoteTerminal()) {
                deliverTerminalOnlyReady();
            } else {
                String targetId = connectedRemote;
                terminalOnlyProbeTimeout = () -> {
                    if (session != null && ready && terminalOnlySession && !terminalOnlyDelivered) {
                        SshHostStore.HostRecord fb = SshHostStore.get(this).fallbackForDevice(targetId);
                        if (fb != null && fb.autoFallback) {
                            end("");
                            ensureTerminalOverlay().openSshHost(fb);
                            toast(L10n.tr("远端主机未启用免 SSH 终端，已自动切换至 SSH 通道"));
                        } else {
                            end(L10n.tr("远端主机未启用免 SSH 远程终端（可在宿主机安全设置中开启，或配置 SSH 通道）。"));
                        }
                    }
                };
                mainHandler.postDelayed(terminalOnlyProbeTimeout, 3500);
            }
            return;
        }
        sessionScreen();
        windowsUnlockChanged();
        if(session.isViewOnly()){if(uuSession!=null)uuSession.showViewOnlyNotice();else if(controls!=null)controls.showViewOnlyNotice();}
        restoreMicrophoneIfReady();
        if(!canUsePictureInPicture())prepareBackgroundSession(true);
        if(videoSettings.supported&&videoSettings.requestId==0)updateVideoSettings(videoSettings.selection, 0);
        if(foreground&&preferences.getBoolean("networkConsent",false))remoteVersionCheck.connected();
    }

    private void deliverTerminalOnlyReady() {
        if (!terminalOnlySession || terminalOnlyDelivered || session == null) return;
        terminalOnlyDelivered = true;
        if (terminalOnlyProbeTimeout != null) {
            mainHandler.removeCallbacks(terminalOnlyProbeTimeout);
            terminalOnlyProbeTimeout = null;
        }
        String title = !connectedHostName.isEmpty() ? connectedHostName : connectedRemote;
        ensureTerminalOverlay().openP2pTerminal(title);
    }
    @Override public void ended(String reason){
        if(session!=null)end(reason);
    }
    void copyDiagnostics(boolean failure) {
        String directory = new java.io.File(getNoBackupFilesDir(), "diagnostics").getAbsolutePath();
        String report = NativeSession.diagnosticReport(directory, host, port, failure);
        if (report.isEmpty()) { toast(L10n.tr("复制失败，请重试")); return; }
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("CrossDesk",
                "CrossDesk " + applicationVersion() + " (Android)\n" + report));
        toast(L10n.tr("已复制到剪贴板"));
    }

    @Override public void signalingEnded(String reason){
        stopSignaling();signalError=reason;renderSignaling();
        if(session!=null&&!ready&&!connectedRemote.contains(":"))end(reason);
    }
    @Override public void hostKeyChanged(String oldKey,String newKey){
        if(session==null)return;
        boolean viewOnly=session.isViewOnly();
        boolean termOnly=terminalOnlySession;
        String id=connectedRemote;
        end("");
        if(!foreground || !newKey.matches("[0-9a-f]{64}"))return;
        String keys=oldKey+"\n↓\n"+newKey;
        new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.WARNING_AMBER)
                .setTitle(L10n.tr("设备身份已变化"))
                .setMessage(L10n.tr("核对以下公钥指纹后，重新输入密码。") + "\n\n" + keys)
                .setNegative(L10n.tr("取消"), null)
                .setNeutral(L10n.tr("复制指纹"), () -> getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("CrossDesk", keys)))
                .setPositive(L10n.tr("连接新设备"), () -> { expectedHostKey = newKey; passwordSheet(id, "", true, viewOnly, termOnly); })
                .show();
    }
    @Override public void passwordRejected(){
        if(session==null)return;
        String id=connectedRemote;boolean remember=rememberPassword;
        boolean viewOnly=session.isViewOnly();
        boolean termOnly=terminalOnlySession;
        if (!ready && session.savedCredential && !history.rejectSavedPassword(serverKey(), id))
            toast(L10n.tr("保存失败，请重试"));
        end("");
        // Let the user replace an expired credential; never retry it automatically.
        if(foreground)passwordSheet(id,L10n.tr("访问密码错误，请重新输入"),remember,viewOnly,termOnly);
    }
    private void cancelVideoSettingsTimeout(){if(videoSettingsTimeout!=null)mainHandler.removeCallbacks(videoSettingsTimeout);videoSettingsTimeout=null;}
    private void showRemoteUpdate(){
        if(!ready||session==null||!foreground||pictureInPictureUi||isInPictureInPictureMode()||isFinishing()||!preferences.getBoolean("networkConsent",false))return;
        remoteUpdateDialog = new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.BRAND_BLUE)
                .setTitle(L10n.tr("升级提示"))
                .setMessage(L10n.tr(RemoteVersionCheck.NOTICE))
                .setCancelable(false)
                .setPositive(L10n.tr("知道了"), null)
                .setOnDismissListener(dialog -> remoteUpdateDialog = null)
                .show();
    }
    private void resetRemoteVersionCheck(){
        remoteVersionCheck.reset();
        if(remoteUpdateDialog!=null){remoteUpdateDialog.dismiss();remoteUpdateDialog=null;}
    }
    private void cancelDisplayResolutionTimeout(){if(displayResolutionTimeout!=null)mainHandler.removeCallbacks(displayResolutionTimeout);displayResolutionTimeout=null;}
    private final Runnable matchDisplay = () -> {
        View viewportHost = uuSession != null ? uuSession : video;
        if (!ready || !foreground || !resumed || session == null || viewportHost == null || session.isViewOnly()
                || session.otherControllersConnected || session.frameDisplay != selectedDisplay
                || pictureInPictureUi || isInPictureInPictureMode() || !hasNetworkConsent()
                || !session.privacyScreen.isUserDesktop() || session.privacyScreen.unlockNotice || !"session".equals(page)) return;
        if (Build.VERSION.SDK_INT < 30) {
            Rect visible = new Rect();
            viewportHost.getWindowVisibleDisplayFrame(visible);
            if (viewportHost.getRootView().getHeight() - visible.bottom > dp(80)) return;
        }
        RemoteDisplayResolutions.Display display = displayResolutions.display(selectedDisplay);
        if (display == null) return;
        RemoteDisplayResolutions.Request request = displayResolutions.match(display, viewportHost.getWidth(),
                viewportHost.getHeight(), "macos".equals(hostPlatform), session.privacyScreen.active());
        // Match first so a temporary output gets its own saved DPI.
        if (request == null && displayResolutions.needsScaleCheck(display))
            request = displayResolutions.beginScale(selectedDisplay, session.savedDisplayScale(display), true);
        sendDisplayResolution(request);
    };
    private void scheduleDisplayFollow() {
        mainHandler.removeCallbacks(matchDisplay);
        RemoteDisplayResolutions.Display display = displayResolutions.display(selectedDisplay);
        if (!displayResolutions.pending && display != null &&
                (displayResolutions.following.contains(display.key) || displayResolutions.needsScaleCheck(display)))
            mainHandler.postDelayed(matchDisplay, displayResolutions.retryingResize() ? 1000 : 350);
    }
    private void updateDisplayResolution(boolean follow, RemoteDisplayResolutions.Mode mode) {
        if (!ready || session == null || session.isViewOnly() || !hasNetworkConsent() || displayResolutions.pending
                || !session.privacyScreen.isUserDesktop() || session.privacyScreen.unlockNotice) return;
        RemoteDisplayResolutions.Display display = displayResolutions.display(selectedDisplay);
        if (display == null || display.modes.isEmpty()) return;
        if (!follow) {
            if (mode == null) mode = displayResolutions.fixedMode(display);
            if (mode == null || !display.supports(mode)) return;
            if (display.virtualFollow || !display.current.same(mode)) {
                sendDisplayResolution(displayResolutions.begin(selectedDisplay, mode));
                return;
            }
        }
        displayResolutions.select(display, follow);
        session.rememberDisplayResolution(display, follow);
        if (controls != null) controls.displayResolutions(displayResolutions, selectedDisplay);
        if (uuSession != null) uuSession.onDisplayResolutionsChanged(displayResolutions, selectedDisplay);
        scheduleDisplayFollow();
    }
    private void sendDisplayResolution(RemoteDisplayResolutions.Request request) {
        if (request != null) {
            cancelDisplayResolutionTimeout();
            session.displayResolution(request);
            displayResolutionTimeout = () -> displayResolutionFailed(request.id);
            mainHandler.postDelayed(displayResolutionTimeout,
                    request.scalePercent == 0 && (request.virtualFollow || request.fixedOnVirtualDisplay) ? 30000 : 10000);
        }
        if (controls != null) controls.displayResolutions(displayResolutions, selectedDisplay);
        if (uuSession != null) uuSession.onDisplayResolutionsChanged(displayResolutions, selectedDisplay);
    }
    @Override public void displayResolutionFailed(long requestId) {
        displayResolutions.expire(requestId);
        if (!displayResolutions.pending) cancelDisplayResolutionTimeout();
        if (controls != null) controls.displayResolutions(displayResolutions, selectedDisplay);
        if (uuSession != null) uuSession.onDisplayResolutionsChanged(displayResolutions, selectedDisplay);
        scheduleDisplayFollow();
    }
    private RemoteVideoSettings loadVideoDefaults(SharedPreferences defaults) {
        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        return new RemoteVideoSettings(defaults, Math.max(metrics.widthPixels, metrics.heightPixels));
    }
    private void resetVideoSettings(){
        mainHandler.removeCallbacks(matchDisplay);
        cancelDisplayResolutionTimeout();displayResolutions=new RemoteDisplayResolutions();
        cancelVideoSettingsTimeout();
        videoSettings = loadVideoDefaults(sessionDefaults);
    }
    private void updateVideoSettings(RemoteVideoSettings.Values value, int saveFields){
        if(!ready||session==null||!hasNetworkConsent())return;
        long request=videoSettings.begin(value, saveFields);if(request<0)return;
        cancelVideoSettingsTimeout();if(controls!=null)controls.videoSettings(videoSettings);if(uuSession!=null)uuSession.onVideoSettingsChanged(videoSettings);session.videoSettings(value,request);
        videoSettingsTimeout=()->{videoSettings.expire(request);if(controls!=null)controls.videoSettings(videoSettings);if(uuSession!=null)uuSession.onVideoSettingsChanged(videoSettings);};mainHandler.postDelayed(videoSettingsTimeout,5000);
    }
    @Override public void cursorChanged(int shape, RemoteCursorBitmap bitmap, boolean positionUpdate) {
        if (video != null && session != null) {
            video.setCursor(shape, bitmap);
            if (positionUpdate) video.setHostCursor(session.cursorDisplay, session.cursorX, session.cursorY);
        }
        if (uuSession != null && session != null) {
            uuSession.onCursorChanged(shape, bitmap, positionUpdate,
                    session.cursorDisplay, session.cursorX, session.cursorY);
        }
    }
    @Override public void data(JSONObject message){
        if(session==null)return;
        if (message.optInt("type", -1) == 24) {
            JSONObject focus = message.optJSONObject("text_focus");
            if (session.consumeTextFocus(focus, selectedDisplay) && acceptsRemoteKeys()) {
                if (uuSession != null) uuSession.showKeyboardForTextField();
                else if (controls != null) controls.showKeyboardForTextField();
            }
            return;
        }
        if(message.optInt("type",-1)==3||message.optInt("type",-1)==16){
            session.receiveDisplayResolutions(displayResolutions, message);
            if(!displayResolutions.pending)cancelDisplayResolutionTimeout();
            if(controls!=null)controls.displayResolutions(displayResolutions,selectedDisplay);
            if(uuSession!=null)uuSession.onDisplayResolutionsChanged(displayResolutions,selectedDisplay);
            scheduleDisplayFollow();
            if(message.optInt("type",-1)==16)return;
        }
        if(message.optInt("type",-1)==5){
            JSONObject service=message.optJSONObject("service_status");
            remoteServiceAvailable=service!=null&&service.optBoolean("available",false);
            if(uuSession!=null)uuSession.onRemoteServiceStatusChanged(remoteServiceAvailable);
            boolean available = session.privacyScreen.isUserDesktop();
            if (available != displayResolutions.desktopAvailable) {
                displayResolutions.desktopAvailable = available;
                displayResolutions.invalidateViewport();
                if (controls != null) controls.displayResolutions(displayResolutions, selectedDisplay);
                if (uuSession != null) uuSession.onDisplayResolutionsChanged(displayResolutions, selectedDisplay);
                scheduleDisplayFollow();
            }
            return;
        }
        if(message.optInt("type",-1)==12){
            if(!ready)return;
            videoSettings.receive(message);
            if(!videoSettings.pending)cancelVideoSettingsTimeout();
            if(controls!=null)controls.videoSettings(videoSettings);
            if(uuSession!=null)uuSession.onVideoSettingsChanged(videoSettings);
            return;
        }
        JSONObject info=message.optJSONObject("host_info");
        if(info!=null){
            if (selectedDisplay != session.selectedDisplay) showDisplay(session.selectedDisplay);
            hostPlatform=info.optString("platform","");
            loadKeyboardMapping();
            String hn=info.optString("host_name","");
            if(!hn.isEmpty())connectedHostName=hn;
            JSONArray list=info.optJSONArray("displays");if(list!=null)displays=list;history.metadata(serverKey(),connectedRemote,info.optString("host_name"),hostPlatform);
            wakeOffer = info.optJSONObject("wake_on_lan");
            if (ready) history.wakeProfile(serverKey(), connectedRemote, wakeOffer, true);
            if(controls!=null)controls.setHostPlatform(hostPlatform);
            syncKeyboardCapture();
            if(video!=null)video.refreshCursorVisibility();
            if(controls!=null)controls.refreshTouchCapability();
            boolean wasSupported=videoSettings.supported;videoSettings.setSupported(info.optBoolean("supports_video_settings", false), info.optBoolean("supports_high_frame_rate", false));
            if(!videoSettings.supported)cancelVideoSettingsTimeout();
            if(controls!=null)controls.videoSettings(videoSettings);
            if(uuSession!=null){
                uuSession.onHostInfoChanged(!connectedHostName.isEmpty()?connectedHostName:connectedRemote,hostPlatform,displays,selectedDisplay,remoteServiceAvailable);
                uuSession.onVideoSettingsChanged(videoSettings);
            }
            if(videoSettings.supported&&!wasSupported&&!terminalOnlySession)updateVideoSettings(videoSettings.selection, 0);
            if(foreground&&preferences.getBoolean("networkConsent",false))remoteVersionCheck.hostInfo(info);
            if (terminalOnlySession && ready && !terminalOnlyDelivered) {
                if (session.supportsRemoteTerminal()) {
                    deliverTerminalOnlyReady();
                } else {
                    String targetId = connectedRemote;
                    SshHostStore.HostRecord fb = SshHostStore.get(this).fallbackForDevice(targetId);
                    if (fb != null && fb.autoFallback) {
                        end("");
                        ensureTerminalOverlay().openSshHost(fb);
                        toast(L10n.tr("远端主机已关闭免 SSH 终端，已自动切换至 SSH 通道"));
                    } else {
                        end(L10n.tr("远端主机已关闭免 SSH 远程终端，请在该主机安全设置中开启，或配置 SSH 通道。"));
                    }
                }
            } else {
                restoreMicrophoneIfReady();
            }
        }
    }
    private void dismissWindowsUnlock() {
        if (windowsUnlockDialog != null) windowsUnlockDialog.dismiss();
        windowsUnlockDialog = null;
    }
    @Override public void windowsUnlockChanged() {
        NativeSession current = session;
        if (current == null || !current.hasWindowsUnlockOffer()) { dismissWindowsUnlock(); return; }
        if (windowsUnlockDialog != null || !ready || !foreground || !resumed || pictureInPictureUi ||
                isInPictureInPictureMode() || current.isViewOnly() || !hasNetworkConsent() || isFinishing()) return;
        if (current.trySavedWindowsUnlock()) return;
        releaseKeys();
        if (controls != null) { controls.closeKeyboard(); controls.cancelMouseInput(); }
        if (video != null) video.releaseMouse();
        LinearLayout content = column();
        content.setPadding(dp(24), dp(12), dp(24), dp(4));
        EditText password = field(L10n.tr("Windows 账号密码"),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setSaveEnabled(false);
        password.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        content.addView(password, ui.size(-1, 48));
        CheckBox blank = blankAccountOption(password);
        if (current.unlockAllowsBlank) content.addView(blank);
        blank.setChecked(current.hasBlankUnlockDraft());
        CheckBox useDraft = new CheckBox(this);
        if (current.hasUnlockDraft() && !current.hasBlankUnlockDraft()) {
            useDraft.setText(L10n.tr("确认使用已填写的密码解锁此 Windows 账号"));
            useDraft.setOnCheckedChangeListener((button, checked) -> {
                if (checked) { blank.setChecked(false); password.setText(""); }
                password.setVisibility(checked ? View.GONE : View.VISIBLE);
                blank.setVisibility(checked ? View.GONE : View.VISIBLE);
            });
            useDraft.setChecked(true);
            content.addView(useDraft, 0);
        }
        CheckBox remember = new CheckBox(this);
        remember.setText(L10n.tr("下次直接登录"));
        remember.setChecked(current.hasUnlockDraft());
        content.addView(remember);
        content.addView(text(L10n.tr("保存在本机，供解锁此设备上的账号时使用。"), 12, false));
        content.addView(ui.action(L10n.tr("在 Windows 登录界面使用 PIN"), ui.blue, this::dismissWindowsUnlock));
        final Dialog[] dlgRef = new Dialog[1];
        Dialog dialog = new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO)
                .setTitle(L10n.tr("远端 Windows 已锁屏"))
                .setView(content)
                .setSecure(true)
                .setPositiveAutoDismiss(false)
                .setNegative(L10n.tr("取消"), null)
                .setPositive(L10n.tr("解锁"), () -> {
                    if (current == session && current.confirmWindowsUnlock(password.getText().toString(),
                            blank.isChecked(), remember.isChecked(), useDraft.isChecked())) {
                        if (dlgRef[0] != null) dlgRef[0].dismiss();
                    } else {
                        toast(L10n.tr("无法提交 Windows 密码。"));
                    }
                })
                .setOnDismissListener(d -> {
                    password.setText("");
                    if (current.hasWindowsUnlockOffer()) current.cancelWindowsUnlock();
                    if (windowsUnlockDialog == dlgRef[0]) windowsUnlockDialog = null;
                    syncKeyboardCapture();
                })
                .show();
        dlgRef[0] = dialog;
        windowsUnlockDialog = dialog;
    }

    private void dismissPrivacyUnlockDialog() {
        if (privacyUnlockDialog != null) { privacyUnlockDialog.dismiss(); privacyUnlockDialog = null; }
    }
    private static final int MICROPHONE_PERMISSION = 44;
    private NativeSession microphonePermissionSession;
    private long microphonePermissionRequest;
    private void restoreMicrophoneIfReady() {
        if (session != null && ready && foreground && !pictureInPictureUi && !isInPictureInPictureMode() &&
                !isFinishing() && hasNetworkConsent()) session.restoreMicrophoneIfReady();
    }
    private void toggleMicrophone() {
        if (session == null || !ready || !foreground || pictureInPictureUi) return;
        if (session.microphonePending()) { session.disableMicrophone(); return; }
        long request = session.beginMicrophone();
        if (request == 0) return;
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            session.microphonePermission(request, true);
        } else {
            microphonePermissionSession = session;
            microphonePermissionRequest = request;
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, MICROPHONE_PERMISSION);
        }
    }
    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == CAMERA_PERMISSION) {
            showQrScannerDialogNow();
            return;
        }
        if (code != MICROPHONE_PERMISSION) return;
        if (session != null && session == microphonePermissionSession && foreground && !pictureInPictureUi)
            session.microphonePermission(microphonePermissionRequest,
                    results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED);
        microphonePermissionSession = null;
    }
    @Override public void microphoneChanged() {
        if (controls != null) controls.refreshSessionControls();
        if (uuSession != null) uuSession.onMicrophoneChanged();
    }
    @Override public void privacyChanged() {
        if (controls != null && session != null) controls.privacyScreen(session.privacyScreen);
        if (uuSession != null) uuSession.onPrivacyChanged();
        if (!ready || session == null || !session.privacyScreen.unlockNotice) {
            dismissPrivacyUnlockDialog(); return;
        }
        if (!foreground || pictureInPictureUi || isInPictureInPictureMode() || isFinishing()) return;
        if (privacyUnlockDialog == null) {
            releaseKeys();
            if (controls != null) { controls.closeKeyboard(); controls.cancelMouseInput(); }
            if (video != null) video.releaseMouse();
            if (uuSession != null) uuSession.onPauseOrFocusLost();
            LinearLayout body = ui.column();
            privacyUnlockMessage = ui.text("", 14, false);
            privacyUnlockMessage.setTextColor(SECONDARY);
            privacyUnlockMessage.setLineSpacing(dp(3), 1f);
            body.addView(privacyUnlockMessage);
            ui.gap(body, 16);
            LinearLayout btns = row();
            TextView confirmBtn = LiquidGlass.secondaryButton(this, L10n.tr("确认"), false, () -> {
                if (session != null) session.privacyScreen.unlockNotice = false;
                scheduleDisplayFollow();
                dismissPrivacyUnlockDialog();
            });
            privacyUnlockConfirm = LiquidGlass.primaryButton(this, L10n.tr("锁定"), false, () -> {
                if (session != null) session.lockPrivacy();
            });
            LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, dp(LiquidGlass.H_LG), 1);
            lp1.setMarginEnd(dp(10));
            btns.addView(confirmBtn, lp1);
            btns.addView(privacyUnlockConfirm, new LinearLayout.LayoutParams(0, dp(LiquidGlass.H_LG), 1));
            body.addView(btns);
            privacyUnlockDialog = new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.WARNING_AMBER)
                    .setTitle(L10n.tr("隐私屏已被解锁"))
                    .setView(body)
                    .setCancelable(false)
                    .setOnDismissListener(d -> {
                        privacyUnlockDialog = null;
                        privacyUnlockMessage = null;
                        privacyUnlockConfirm = null;
                    })
                    .show();
        }
        String feedback = session.privacyScreen.feedback(android.os.SystemClock.elapsedRealtime());
        if (privacyUnlockMessage != null) {
            privacyUnlockMessage.setText(L10n.tr("被控端已通过组合键解除隐私屏。点击“锁定”将重新开启隐私屏，并禁止本机使用组合键解锁。")
                    + (feedback.isEmpty() ? "" : "\n\n" + feedback));
        }
        if (privacyUnlockConfirm != null) {
            boolean canLock = !session.isViewOnly() && session.privacyScreen.canLock(android.os.SystemClock.elapsedRealtime());
            privacyUnlockConfirm.setEnabled(canLock);
            privacyUnlockConfirm.setAlpha(canLock ? 1f : 0.38f);
        }
    }
    @Override public void videoSize(int width, int height) {
        videoWidth = width;
        videoHeight = height;
        if (video != null) video.videoSize(width, height,
                session != null && session.frameDisplay == selectedDisplay ? selectedDisplay : -1);
        if (controls != null) controls.videoSize(width, height);
        if (uuSession != null) uuSession.onRemoteVideoSize(width, height);
        scheduleDisplayFollow();
        pictureInPicture.videoSize(width, height);
        updatePictureInPicture();
    }
    @Override public void clipboard(String value) {
        remoteClipboard = value;
        if (session != null) session.clipboardSync.receive(value);
        if (uuSession != null) uuSession.onRemoteClipboard(value);
    }
    @Override public void statistics(RemoteNetworkStatistics.Snapshot value) {
        if (controls != null) controls.statistics(value);
        if (uuSession != null) uuSession.onNetworkStatistics(value);
        if (value.fps > 0) capturePreviewIfNeeded();
    }
    @Override public boolean onGenericMotionEvent(MotionEvent event) {
        if (resumed && "session".equals(page) && uuSession != null && uuSession.forwardGenericMotion(event)) {
            return true;
        }
        // Position-class touchpad wheels follow keyboard focus. Give local controls first refusal.
        if (resumed && "session".equals(page) && video != null && controls != null && controls.acceptsTouchpadScroll()
                && video.forwardRawTouchpadScroll(event)) return true;
        return super.onGenericMotionEvent(event);
    }

    private boolean acceptsRemoteKeys() {
        return foreground && resumed && ready && session != null && !session.isClosed() &&
                !session.isViewOnly() && "session".equals(page) && !pictureInPictureUi &&
                !isInPictureInPictureMode() && privacyUnlockDialog == null && windowsUnlockDialog == null && hasWindowFocus();
    }

    private void syncKeyboardCapture() {
        if (Build.VERSION.SDK_INT < 36 || Build.VERSION.SDK_INT_FULL < Build.VERSION_CODES_FULL.BAKLAVA_1) return;
        View focus = getCurrentFocus();
        boolean uuActive = uuSession != null && !uuSession.hasBlockingOverlayOpen()
                && (!(focus instanceof EditText) || uuSession.isImeProxyFocused());
        boolean legacyActive = uuSession == null && controls != null && !controls.menuOpen()
                && (!(focus instanceof EditText) || focus instanceof RemoteKeyboardInput);
        boolean capture = acceptsRemoteKeys() && "windows".equals(hostPlatform) && (uuActive || legacyActive);
        if (keyboardCaptureRequested == capture) return;
        keyboardCaptureRequested = capture;
        if (!capture) releaseKeys();
        Window window = getWindow();
        WindowManager.LayoutParams attrs = window.getAttributes();
        attrs.setKeyboardCaptureEnabled(capture);
        window.setAttributes(attrs);
    }

    private boolean useLayoutText() {
        if (session == null || !session.supportsTextInput()) return false;
        if (uuSession != null) return !uuSession.isKeymappingActive();
        return controls != null && !controls.gameModeActive();
    }

    private final java.util.Set<Integer> uuRightBackDevices = new java.util.HashSet<>();

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if ("session".equals(page) && uuSession != null && ready && session != null && !session.isClosed()) {
            if (uuSession.capturePhysicalKeyInEditorIfOpen(event)) {
                return true;
            }
        }
        return forwardRemoteKey(event, false) || super.dispatchKeyEvent(event);
    }

    private boolean forwardRemoteKey(KeyEvent event, boolean preIme) {
        int keyCode = event.getKeyCode(), deviceId = event.getDeviceId();
        if (preIme && keyCode == KeyEvent.KEYCODE_BACK) return false;
        if (event.getAction() == KeyEvent.ACTION_UP) {
            // Release the original route even if the modifier state or focused view changed.
            if (keyCode == KeyEvent.KEYCODE_BACK && !RemotePhysicalKeyboard.isEscBack(event)) {
                if (uuSession != null && uuRightBackDevices.remove(deviceId)) {
                    uuSession.handleHardwareRightButtonBack(deviceId, false);
                    return true;
                }
                if (video != null && video.mouseInput.backButtonUp(deviceId)) return true;
            }
            return physicalKeyboard.up(deviceId, keyCode);
        }
        boolean menuBlocking = (uuSession != null && uuSession.hasBlockingOverlayOpen())
                || (controls != null && controls.menuOpen());
        if (event.getAction() != KeyEvent.ACTION_DOWN || !acceptsRemoteKeys() || menuBlocking) {
            return false;
        }
        InputDevice device = event.getDevice();
        boolean hardware = device != null && !device.isVirtual() && (event.getFlags() & KeyEvent.FLAG_SOFT_KEYBOARD) == 0
                && (event.isFromSource(InputDevice.SOURCE_KEYBOARD) || RemotePhysicalKeyboard.isEscBack(event));
        if (preIme && !hardware) return false;
        if (hardware && (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
                && event.hasModifiers(KeyEvent.META_CTRL_ON | KeyEvent.META_ALT_ON)
                && event.getRepeatCount() == 0) {
            if (uuSession != null && uuSession.hasPhysicalMouseConnected()) {
                uuSession.onToggleMouseLockShortcut();
                physicalKeyboard.consumeLocally(event);
                return true;
            }
            if (controls != null && controls.toggleMouseCapture()) {
                physicalKeyboard.consumeLocally(event);
                return true;
            }
        }
        View focus = getCurrentFocus();
        boolean uuImeProxy = uuSession != null && uuSession.isImeProxyFocused();
        boolean remoteEditor = (focus instanceof RemoteKeyboardInput) || uuImeProxy;
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (menuBlocking || (focus instanceof EditText && !remoteEditor))
                return false;
            if (RemoteMouseInput.isRightButtonBack(event, mouseBackAsRightClick)) {
                if (uuSession != null && !uuSession.isKeymappingActive()) {
                    if (event.getRepeatCount() == 0 && uuRightBackDevices.add(deviceId)) {
                        uuSession.handleHardwareRightButtonBack(deviceId, true);
                    }
                    return true;
                }
                if (video != null && controls != null && controls.acceptsRemappedMouseButton()) {
                    video.mouseInput.backButtonDown(deviceId, event.getRepeatCount());
                    return true;
                }
            }
            if (!RemotePhysicalKeyboard.isEscBack(event)) return false;
        }
        boolean shortcut = event.isCtrlPressed() || event.isAltPressed() || event.isMetaPressed() ||
                (hardware && physicalKeyboard.hasShortcutModifier());
        int vk = KeyMap.windowsCode(keyCode);
        boolean custom = hardware && mappingEnabled();
        boolean mapped = custom && (mappedKeys.contains(vk) || mappedShortcuts.stream().anyMatch(physicalKeyboard::isHeld) ||
                mappedKeys.contains(vk | (KeyboardMappingDialog.modifiers(event) << 16)));
        if (hardware && !custom && uuSession != null && uuSession.isRightAltToEscEnabled()
                && keyCode == KeyEvent.KEYCODE_ALT_RIGHT) {
            if (event.getRepeatCount() == 0 && session != null) {
                session.key(0x1B, true, "", false);
                session.key(0x1B, false, "", false);
            }
            physicalKeyboard.consumeLocally(event);
            return true;
        }
        boolean layoutText = hardware && !mapped && useLayoutText();
        if (layoutText && physicalKeyboard.layoutChord(event)) shortcut = false;
        final boolean forwardShortcut = shortcut;
        boolean preferImeKeys = session.prefersImeKeys();
        boolean swap = hardware && !custom && swapMacCtrlCmd();
        return physicalKeyboard.down(event, hardware, layoutText, preferImeKeys, swap, mapped, code -> {
            if (!(focus instanceof EditText)) return true;
            if (!remoteEditor) return false;
            boolean forward = mapped || (hardware && preferImeKeys) || forwardShortcut ||
                    code == 17 || code == 18 || code == 91 || code == 27 || code == 9 ||
                    (code >= 33 && code <= 40) || code == 45 || code == 46 || (code >= 112 && code <= 123);
            if (uuImeProxy) {
                return forward && uuSession.prepareRemoteKeyForImeProxy();
            }
            RemoteKeyboardInput editor = (RemoteKeyboardInput) focus;
            if (!editor.isAcceptingInput()) return true;
            return forward && editor.prepareRemoteKey();
        });
    }

    private void releaseKeys() {
        physicalKeyboard.releaseAll();
        uuRightBackDevices.clear();
        if (uuSession != null) uuSession.onPauseOrFocusLost();
    }
    private void navigateBack(){if(backAction==null)return;navigatingBack=true;try{backAction.run();}finally{navigatingBack=false;}}
    private boolean isAndroidTv() {
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_TYPE_MASK)
                == Configuration.UI_MODE_TYPE_TELEVISION;
    }
    private void back() {
        if (session != null && ready) {
            if (uuSession != null) {
                uuSession.handleBackPressed();
            } else if (controls != null && !controls.dismissPanelOnBack() && isAndroidTv() &&
                    !pictureInPictureUi && !isInPictureInPictureMode()) {
                controls.showControlsMenu();
            }
            return;
        }
        pageHost.finish();
        if (session != null) end("");
        else if (backAction != null) navigateBack();
        else finish();
    }
    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        updateClipboardFocus();
        syncKeyboardCapture();
        if (focus) {
            applySystemBars();
        } else {
            releaseKeys();
            if (video != null) video.releaseMouse();
        }
    }
    @Override public void onMultiWindowModeChanged(boolean multiWindow, Configuration config) {
        super.onMultiWindowModeChanged(multiWindow, config);
        applySystemBars();
        updateWindowOrientation();
    }
    private void updateWindowOrientation() {
        if (terminalOverlay != null && terminalOverlay.isShowing()) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_FULL_USER);
            return;
        }
        if (!page.equals("session")) updateHomeOrientation();
        else if (!isInPictureInPictureMode()) applySessionOrientation();
    }
    // The manifest keeps key dispatch enabled so hardware Back events retain their source.
    @SuppressWarnings("deprecation")
    @android.annotation.SuppressLint("GestureBackNavigation") @Override public void onBackPressed(){back();}
    @Override public void onConfigurationChanged(Configuration config){
        super.onConfigurationChanged(config);
        // 会话或终端窗口打开时延后应用主题切换，避免意外重建销毁终端与连接；终端窗口打开时同步刷新其浅/深色主题。
        if(session==null&&(terminalOverlay==null||!terminalOverlay.isShowing())&&themeChanged()){recreateForTheme();return;}
        if(terminalOverlay!=null&&terminalOverlay.isShowing()){
            LiquidGlass.applyThemeChoice(this, themeMode);
            terminalOverlay.syncThemeIfShowing();
        }
        releaseKeys();
        updateWindowOrientation();
        if ("home".equals(page) && shouldUseWideHomeLayout(config) != homeWideLayout) {
            home("");
        }
        if(safeArea!=null)safeArea.requestApplyInsets();
        sizePasswordDialog();
        if(privacyDialog instanceof PrivacyConsentDialog)((PrivacyConsentDialog)privacyDialog).updateSize();
        if(controls!=null&&!pictureInPictureUi)controls.post(controls::constrainPanels);
        if(video!=null)video.post(this::updatePictureInPicture);
        if(uuSession!=null){
            uuSession.onOrientationChanged(config);
            uuSession.post(this::updatePictureInPicture);
        }
    }
    private boolean supportsPictureInPicture(){return getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE);}
    private boolean canUsePictureInPicture(){
        if(!preferences.getBoolean(AUTO_PICTURE_IN_PICTURE, true) || !supportsPictureInPicture())return false;
        android.app.AppOpsManager ops=getSystemService(android.app.AppOpsManager.class);
        int mode=ops.checkOpNoThrow(android.app.AppOpsManager.OPSTR_PICTURE_IN_PICTURE,android.os.Process.myUid(),getPackageName());
        return mode==android.app.AppOpsManager.MODE_ALLOWED||mode==android.app.AppOpsManager.MODE_DEFAULT;
    }
    private void captureBackgroundSession(){
        BackgroundSession retained=backgroundSession;if(retained==null)return;
        retained.identity=localIdentity;retained.signalState=signalState;retained.platform=hostPlatform;retained.hostName=connectedHostName;retained.displays=displays;
        retained.muted=session!=null?session.isMuted():muted;retained.selectedDisplay=selectedDisplay;retained.remoteServiceAvailable=remoteServiceAvailable;
        retained.clipboard=remoteClipboard;retained.videoSettings=videoSettings;retained.displayResolutions=displayResolutions;
        retained.width=videoWidth;retained.height=videoHeight;
        retained.terminalOnly=terminalOnlySession;
    }
    private boolean prepareBackgroundSession(boolean inform){
        if(!ready||session==null||session.isClosed()||isFinishing()||!hasNetworkConsent())return false;
        if(backgroundSession!=null&&!backgroundSession.ended)return RemoteSessionService.current()==backgroundSession;
        BackgroundSession retained=new BackgroundSession(this,session,host,port,connectedRemote);
        backgroundSession=retained;captureBackgroundSession();retained.attach(this);session.setListener(retained);
        if(!RemoteSessionService.retain(this,retained)){
            session.setListener(this);retained.detach(this);backgroundSession=null;
            if(inform)toast(L10n.tr("后台保活未能启动，请保持应用在前台"));return false;
        }
        if(inform){
            toast(L10n.tr("已启用后台保活，可从连接通知返回或断开"));
            requestBackgroundNotifications();
        }
        return true;
    }
    private void requestBackgroundNotifications(){
        if(android.os.Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED&&!preferences.getBoolean("notificationPermissionAsked",false)){
            preferences.edit().putBoolean("notificationPermissionAsked",true).apply();
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},43);
        }
    }
    private boolean restoreBackgroundSession(){
        BackgroundSession retained=backgroundSession!=null?backgroundSession:RemoteSessionService.current();
        if(retained==null)return false;
        if(retained.ended||retained.session.isClosed()||!hasNetworkConsent()||!host.equals(retained.host)||port!=retained.port){
            retained.detach(this);retained.finish(L10n.tr("后台连接已结束，请重新连接"));backgroundSession=null;
            if(session==retained.session)end(retained.endReason);return false;
        }
        boolean rebuild=session!=retained.session||(video==null&&uuSession==null)||!page.equals("session");
        backgroundSession=retained;session=retained.session;
        if(retained.signaling!=null){
            signaling=retained.signaling;retained.signaling=null;signaling.setListener(this);
            signalingServer=serverKey();localIdentity=retained.identity;signalState=retained.signalState;
        }
        connectedRemote=retained.remote;
        terminalOnlySession=retained.terminalOnly;
        terminalOnlyDelivered=retained.terminalOnly;
        sessionDefaults = defaultsForDevice(connectedRemote);
        hostPlatform=retained.platform;loadKeyboardMapping();connectedHostName=retained.hostName;displays=retained.displays;muted=session!=null?session.isMuted():retained.muted;selectedDisplay=retained.selectedDisplay;
        remoteServiceAvailable=retained.remoteServiceAvailable;remoteClipboard=retained.clipboard;
        videoSettings=retained.videoSettings;displayResolutions=retained.displayResolutions;ready=true;retained.attach(this);
        UuSshNative.shared().bindRemoteSession(session, connectedRemote);
        if(retained.terminalOnly){
            refreshActiveTerminalBadge();
            if(UuSshNative.shared().activeTabCount()>0&&(terminalOverlay==null||!terminalOverlay.isShowing())){
                ensureTerminalOverlay().show();
            }
            retained.setBackground(false);signaling(signalState,localIdentity);
            return true;
        }
        if(rebuild)sessionScreen();
        if(videoSettings.supported && videoSettings.requestId == 0) updateVideoSettings(videoSettings.selection, 0);
        if(retained.width>0&&retained.height>0)videoSize(retained.width,retained.height);
        if(controls!=null){controls.setHostPlatform(hostPlatform);controls.setMuted(session.isMuted());controls.videoSettings(videoSettings);controls.displayResolutions(displayResolutions,selectedDisplay);}
        if(uuSession!=null){
            uuSession.onHostInfoChanged(!connectedHostName.isEmpty()?connectedHostName:connectedRemote,hostPlatform,displays,selectedDisplay,remoteServiceAvailable);
            uuSession.onVideoSettingsChanged(videoSettings);
            uuSession.onDisplayResolutionsChanged(displayResolutions,selectedDisplay);
        }
        filesChanged("");
        retained.setBackground(false);signaling(signalState,localIdentity);
        return true;
    }
    private android.app.PictureInPictureParams pictureInPictureParams(){
        Rect source = null;
        if (!pictureInPictureUi && !isInPictureInPictureMode()) {
            if (uuSession != null) source = uuSession.pictureInPictureBounds();
            else if (video != null) source = video.pictureInPictureBounds();
        }
        return pictureInPicture.parameters(source, canUsePictureInPicture());
    }
    private void updatePictureInPicture(){
        if(!supportsPictureInPicture()||isDestroyed())return;
        try{setPictureInPictureParams(pictureInPictureParams());}
        catch(IllegalArgumentException|IllegalStateException error){android.util.Log.w("CrossDesk","Picture in Picture parameters unavailable",error);}
    }
    private void enterRemotePictureInPicture(){
        if(isInPictureInPictureMode())return;
        if(!canUsePictureInPicture()){
            prepareBackgroundSession(false);return;
        }
        if(!pictureInPicture.canEnter()||session==null||session.isClosed()||isFinishing())return;
        android.app.PictureInPictureParams params=pictureInPictureParams();
        setPictureInPictureUi(true);
        boolean entered=false;
        try{entered=enterPictureInPictureMode(params);}
        catch(IllegalArgumentException|IllegalStateException error){android.util.Log.w("CrossDesk","Picture in Picture could not start",error);}
        if(!entered){setPictureInPictureUi(false);prepareBackgroundSession(false);}
    }
    private void setPictureInPictureUi(boolean value){
        pictureInPictureUi=value;
        scheduleDisplayFollow();
        updateClipboardFocus();
        if (value) dismissWindowsUnlock();
        if (session != null) session.setUnlockForeground(!value && foreground && resumed);
        if (value && session != null) session.stopMicrophone();
        syncKeyboardCapture();
        if(value){releaseKeys();hideKeyboard();pageHost.finish();if(disconnectDialog!=null)disconnectDialog.dismiss();if(remoteUpdateDialog!=null)remoteUpdateDialog.dismiss();}
        if(controls!=null)controls.setPictureInPicture(value);
        if(video!=null)video.setPictureInPicture(value);
        if(uuSession!=null)uuSession.setPictureInPicture(value);
        if(safeArea!=null)safeArea.requestApplyInsets();
    }
    @Override protected void onUserLeaveHint(){
        super.onUserLeaveHint();
        if(documentSession!=null)return;
        if(!canUsePictureInPicture()||!pictureInPicture.canEnter())prepareBackgroundSession(false);
        else if(android.os.Build.VERSION.SDK_INT<31)enterRemotePictureInPicture();
    }
    @Override public void onPictureInPictureModeChanged(boolean active,Configuration config){
        super.onPictureInPictureModeChanged(active,config);
        if(active){enteredPictureInPicture=true;markSignalingBackgrounded();}
        else if(resumed)verifySignaling();
        setPictureInPictureUi(active);
        if(!active&&video!=null)video.post(this::updatePictureInPicture);
        if(!active&&uuSession!=null)uuSession.post(this::updatePictureInPicture);
    }
    @android.annotation.TargetApi(31)
    @Override public void onPictureInPictureUiStateChanged(android.app.PictureInPictureUiState state){
        super.onPictureInPictureUiStateChanged(state);
        if(android.os.Build.VERSION.SDK_INT>=35&&state.isTransitioningToPip())setPictureInPictureUi(true);
    }
    @Override protected void onResume(){super.onResume();resumed=true;verifySignaling();privacyChanged();if(!isInPictureInPictureMode())enteredPictureInPicture=false;setPictureInPictureUi(isInPictureInPictureMode());updatePictureInPicture();updateClipboardFocus();if(ready&&!canUsePictureInPicture())prepareBackgroundSession(true);if(backgroundSession!=null)requestBackgroundNotifications();if(UuSshNative.shared().activeTabCount()>0){UuSshNative.shared().probeSshAlive();refreshActiveTerminalBadge();}mainHandler.postDelayed(this::checkClipboardForShareLink, 300);}

    // =========================================================================
    // One-Click Remote Share / Import / QR Scanner / Clipboard Detection (1A/2A/3A/4A)
    // =========================================================================
    private LinearLayout buildClipboardShareBanner() {
        LinearLayout bar = row();
        bar.setPadding(dp(14), dp(10), dp(10), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(LiquidGlass.isLightTheme() ? 0xF5FFFFFF : 0xF2121D2E);
        bg.setStroke(Math.max(1, dp(1f)), LiquidGlass.withAlpha(LiquidGlass.ACCENT_BLUE, 0.55f));
        bar.setBackground(bg);
        bar.setElevation(dp(14));
        bar.setVisibility(View.GONE);

        LinearLayout textCol = column();
        clipboardBannerTitleView = text("", 13, true);
        clipboardBannerTitleView.setSingleLine(true);
        clipboardBannerTitleView.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(clipboardBannerTitleView);
        clipboardBannerSubView = text("", 11, false);
        clipboardBannerSubView.setTextColor(ui.secondary);
        clipboardBannerSubView.setSingleLine(true);
        clipboardBannerSubView.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(clipboardBannerSubView);
        bar.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1));

        TextView importBtn = LiquidGlass.primaryButton(this, L10n.tr("导入"), true, () -> {
            RemoteShareSupport.Payload p = clipboardBannerPayload;
            if (p != null) {
                lastDismissedShareToken = p.rawToken;
                clipboardBannerPayload = null;
                renderClipboardShareBanner();
                showShareImportDialog(p);
            }
        });
        LinearLayout.LayoutParams ibLp = ui.size(-2, 32);
        ibLp.setMarginStart(dp(8));
        bar.addView(importBtn, ibLp);

        TextView closeBtn = text("×", 18, true);
        closeBtn.setTextColor(ui.secondary);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setOnClickListener(v -> {
            if (clipboardBannerPayload != null) lastDismissedShareToken = clipboardBannerPayload.rawToken;
            clipboardBannerPayload = null;
            renderClipboardShareBanner();
        });
        LinearLayout.LayoutParams cbLp = ui.size(32, 32);
        cbLp.setMarginStart(dp(4));
        bar.addView(closeBtn, cbLp);
        return bar;
    }

    private void renderClipboardShareBanner() {
        if (clipboardShareBannerView == null) return;
        if (clipboardBannerPayload == null || session != null) {
            clipboardShareBannerView.setVisibility(View.GONE);
            return;
        }
        String title = clipboardBannerPayload.deviceName.isEmpty()
                ? clipboardBannerPayload.formattedId()
                : (clipboardBannerPayload.deviceName + " · " + clipboardBannerPayload.formattedId());
        String sub = clipboardBannerPayload.serverDisplayName() + " · "
                + (clipboardBannerPayload.password.isEmpty() ? L10n.tr("连接时输入密码") : L10n.tr("已含密码"));
        clipboardBannerTitleView.setText(L10n.tr("检测到远控分享 · ") + title);
        clipboardBannerSubView.setText(sub);
        clipboardShareBannerView.setVisibility(View.VISIBLE);
    }

    private void checkClipboardForShareLink() {
        if (session != null || isFinishing()) return;
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip() == null || cm.getPrimaryClip().getItemCount() == 0) return;
            CharSequence clip = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
            if (clip == null) return;
            RemoteShareSupport.Payload parsed = RemoteShareSupport.extractAndParse(clip.toString());
            if (parsed == null) return;
            if (parsed.rawToken.equals(lastSelfSharedToken) || parsed.rawToken.equals(lastDismissedShareToken)) return;
            if (localIdentity != null && !localIdentity.isEmpty() && parsed.remoteId.equals(localIdentity)) return;
            clipboardBannerPayload = parsed;
            renderClipboardShareBanner();
        } catch (Exception ignored) {}
    }

    private void handleShareIntent(Intent intent) {
        if (intent == null || intent.getData() == null) return;
        String url = intent.getData().toString();
        RemoteShareSupport.Payload parsed = RemoteShareSupport.extractAndParse(url);
        if (parsed != null) {
            intent.setData(null);
            mainHandler.post(() -> showShareImportDialog(parsed));
        }
    }

    private void openQrScanner() {
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, CAMERA_PERMISSION);
            return;
        }
        showQrScannerDialogNow();
    }

    private void showQrScannerDialogNow() {
        new RemoteShareSupport.QrScannerDialog(this, new RemoteShareSupport.QrScannerDialog.Listener() {
            public void onQrDecoded(String text) { handleScannedQrText(text); }
            public void onPickFromGallery() {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("image/*");
                try { startActivityForResult(intent, REQUEST_QR_GALLERY); }
                catch (Exception e) { toast(L10n.tr("此设备没有可用的图片选择器")); }
            }
        }).show();
    }

    private void handleScannedQrText(String text) {
        RemoteShareSupport.Payload parsed = RemoteShareSupport.extractAndParse(text);
        if (parsed != null) {
            showShareImportDialog(parsed);
        } else {
            toast(L10n.tr("未识别到有效的 CrossDesk 分享二维码"));
        }
    }

    private void openImportShareFromClipboardOrManual() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence clip = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
                if (clip != null) {
                    RemoteShareSupport.Payload parsed = RemoteShareSupport.extractAndParse(clip.toString());
                    if (parsed != null) {
                        showShareImportDialog(parsed);
                        return;
                    }
                }
            }
        } catch (Exception ignored) {}

        LinearLayout box = column();
        EditText input = new EditText(this);
        input.setHint(L10n.tr("粘贴 crossdesk:// 口令或整段分享文本…"));
        input.setMinLines(3);
        input.setMaxLines(6);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setTextColor(LiquidGlass.INK_PRIMARY);
        input.setHintTextColor(LiquidGlass.INK_TERTIARY);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setBackground(LiquidGlass.inputFieldDrawable(this, LiquidGlass.R_SM, false));
        box.addView(input, new LinearLayout.LayoutParams(-1, -2));

        new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.BRAND_BLUE)
                .setTitle(L10n.tr("导入远控分享"))
                .setView(box)
                .setNegative(L10n.tr("取消"), null)
                .setNeutral(L10n.tr("扫码"), this::openQrScanner)
                .setPositive(L10n.tr("识别口令"), () -> {
                    RemoteShareSupport.Payload parsed = RemoteShareSupport.extractAndParse(input.getText().toString());
                    if (parsed == null) {
                        toast(L10n.tr("未识别到有效的 CrossDesk 分享口令"));
                    } else {
                        showShareImportDialog(parsed);
                    }
                })
                .show();
    }

    private void showShareDeviceDialog(String server, JSONObject item) {
        String id = item.optString("id", "");
        String name = RecentConnections.displayName(item);
        String savedPwd = "";
        try {
            String loaded = history.password(server, item);
            if (loaded != null) savedPwd = loaded;
        } catch (Exception ignored) {}
        final String finalSavedPwd = savedPwd;
        final boolean[] includePwd = {false};

        LinearLayout box = column();
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView qrIv = new ImageView(this);
        qrIv.setPadding(dp(10), dp(10), dp(10), dp(10));
        GradientDrawable qrBg = new GradientDrawable();
        qrBg.setCornerRadius(dp(14));
        qrBg.setColor(Color.WHITE);
        qrIv.setBackground(qrBg);
        box.addView(qrIv, new LinearLayout.LayoutParams(dp(188), dp(188)));
        ui.gap(box, 10);

        TextView metaTv = text("", 12, false);
        metaTv.setTextColor(ui.secondary);
        metaTv.setGravity(Gravity.CENTER);
        box.addView(metaTv);

        java.util.function.Supplier<RemoteShareSupport.Payload> buildPayload = () -> {
            RemoteShareSupport.Payload p = new RemoteShareSupport.Payload();
            p.remoteId = id;
            p.deviceName = name;
            p.password = includePwd[0] ? finalSavedPwd : "";
            if (!id.contains(":") && !RemoteShareSupport.OFFICIAL_HOST.equalsIgnoreCase(host)) {
                p.serverHost = host;
                p.serverPort = port;
            }
            return p;
        };
        Runnable refresh = () -> {
            RemoteShareSupport.Payload p = buildPayload.get();
            android.graphics.Bitmap bmp = RemoteShareSupport.generateQrBitmap(RemoteShareSupport.encodeUri(p), dp(180));
            if (bmp != null) qrIv.setImageBitmap(bmp);
            metaTv.setText(p.formattedId() + " · " + p.serverDisplayName()
                    + (p.password.isEmpty() ? "" : (" · " + L10n.tr("含密码"))));
        };
        refresh.run();

        if (!finalSavedPwd.isEmpty()) {
            ui.gap(box, 10);
            LinearLayout swRow = row();
            swRow.addView(text(L10n.tr("包含已保存的访问密码"), 13, false), new LinearLayout.LayoutParams(0, -2, 1));
            LiquidGlass.GlassSwitch sw = new LiquidGlass.GlassSwitch(this);
            sw.setChecked(false, false, false);
            sw.setOnCheckedChangeListener((btn, checked) -> { includePwd[0] = checked; refresh.run(); });
            swRow.addView(sw);
            box.addView(swRow, ui.size(-1, -2));
        }

        new LiquidGlass.GlassDialog(this, LiquidGlass.AuroraPreset.BRAND_BLUE)
                .setTitle(L10n.tr("分享远控连接"))
                .setView(box)
                .setNegative(L10n.tr("关闭"), null)
                .setPositive(L10n.tr("复制分享口令"), () -> {
                    String card = RemoteShareSupport.formatShareCard(buildPayload.get());
                    RemoteShareSupport.Payload parsed = RemoteShareSupport.extractAndParse(card);
                    if (parsed != null) lastSelfSharedToken = parsed.rawToken;
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("CrossDesk Share", card));
                    toast(L10n.tr("已复制分享口令"));
                })
                .show();
    }

    private void showShareImportDialog(RemoteShareSupport.Payload payload) {
        if (payload == null) return;
        boolean differs = !payload.isLan() && !payload.endpointKey().equalsIgnoreCase(serverKey());
        String currentLabel = (RemoteShareSupport.OFFICIAL_HOST.equalsIgnoreCase(host) && port == RemoteShareSupport.DEFAULT_SIGNAL_PORT)
                ? L10n.tr("官方服务器") : (host + ":" + port);

        LinearLayout box = column();
        TextView titleTv = text(payload.deviceName.isEmpty() ? payload.formattedId() : payload.deviceName, 16, true);
        box.addView(titleTv);
        ui.gap(box, 4);
        TextView idTv = text("ID: " + payload.formattedId() + (payload.viewOnly ? (" · " + L10n.tr("仅观看")) : ""), 13, false);
        LiquidGlass.applyMono(idTv, 13f, false);
        idTv.setTextColor(ui.secondary);
        box.addView(idTv);
        ui.gap(box, 6);
        TextView nodeTv = text(L10n.tr("目标节点：") + payload.serverDisplayName() + " · "
                + (payload.password.isEmpty() ? L10n.tr("连接时输入密码") : L10n.tr("已含访问密码")), 13, false);
        nodeTv.setTextColor(differs ? LiquidGlass.ACCENT_AMBER : LiquidGlass.ACCENT_BLUE);
        box.addView(nodeTv);

        if (differs) {
            ui.gap(box, 8);
            TextView warn = text(L10n.tr("与当前服务器不同：") + currentLabel + " → " + payload.serverDisplayName(), 12, false);
            warn.setTextColor(LiquidGlass.ACCENT_AMBER);
            box.addView(warn);
        }

        LiquidGlass.GlassDialog dlg = new LiquidGlass.GlassDialog(this,
                differs ? LiquidGlass.AuroraPreset.WARNING_AMBER : LiquidGlass.AuroraPreset.BRAND_BLUE)
                .setTitle(L10n.tr("导入远控分享"))
                .setView(box)
                .setNegative(L10n.tr("取消"), null);
        if (differs) {
            dlg.setNeutral(L10n.tr("保存并切换"), () -> executeImportedShareConnect(payload, false));
            dlg.setPositive(L10n.tr("仅本次临时连接"), () -> executeImportedShareConnect(payload, true));
        } else {
            dlg.setPositive(L10n.tr("立即连接"), () -> executeImportedShareConnect(payload, false));
        }
        dlg.show();
    }

    private void executeImportedShareConnect(RemoteShareSupport.Payload payload, boolean tempSwitch) {
        if (session != null) { toast(L10n.tr("请先断开当前远控会话")); return; }
        if (payload.isLan() || payload.endpointKey().equalsIgnoreCase(serverKey())) {
            launchImportedSharePayload(payload);
            return;
        }
        if (tempSwitch) {
            hasPendingTempServerRestore = true;
            tempRestoreHost = host;
            tempRestorePort = port;
        } else {
            hasPendingTempServerRestore = false;
            if (payload.isSelfHosted()) {
                RemoteShareSupport.SavedServerStore.upsert(preferences, payload.serverHost,
                        payload.serverHost, payload.effectiveServerPort());
            }
        }
        pendingShareConnect = payload;
        host = payload.effectiveHost();
        port = payload.effectiveServerPort();
        preferences.edit().putString("host", host).putInt("port", port).apply();
        toast(L10n.tr("正在切换至 ") + payload.serverDisplayName() + "…");
        ensureSignaling();
    }

    private void launchImportedSharePayload(RemoteShareSupport.Payload payload) {
        if (payload.password.isEmpty()) {
            promptConnection(payload.remoteId, payload.viewOnly);
        } else {
            promptConnectionWithInlinePassword(payload.remoteId, payload.password, false, payload.viewOnly, false);
        }
    }

    private void restoreTemporaryShareServerIfNeeded() {
        if (!hasPendingTempServerRestore || pendingShareConnect != null) return;
        hasPendingTempServerRestore = false;
        String restoreH = tempRestoreHost;
        int restoreP = tempRestorePort;
        mainHandler.post(() -> {
            if (session != null) return;
            host = restoreH;
            port = restoreP;
            preferences.edit().putString("host", host).putInt("port", port).apply();
            ensureSignaling();
            toast(L10n.tr("已自动切回原服务器"));
        });
    }
    // onStart marks a new visit; focus/resume callbacks must not reopen a refused notice.
    @Override protected void onPause(){resumed=false;if(session!=null)session.cancelTextFocus();updateClipboardFocus();dismissWindowsUnlock();if(session!=null)session.setUnlockForeground(false);syncKeyboardCapture();releaseKeys();if(controls!=null)controls.cancelMouseInput();if(video!=null)video.releaseMouse();super.onPause();}
    @Override protected void onStart(){super.onStart();foreground=true;restoreBackgroundSession();appUpdates.setEnabled(hasNetworkConsent());if(!skipThemeConsent&&!hasNetworkConsent())consent(this::renderSignaling);skipThemeConsent=false;ensureSignaling();showConnectionMessage();}
    @Override protected void onStop(){if(wakeDialog!=null)wakeDialog.dismiss();if(session!=null)session.stopMicrophone();dismissPrivacyUnlockDialog();if(controls!=null)controls.closeKeyboard();foreground=false;appUpdateInstaller.stop();appUpdates.setEnabled(false);if(privacyDialog!=null)privacyDialog.dismiss();pageHost.finish();
        markSignalingBackgrounded();
        if(connectionDialog!=null)connectionDialog.dismiss();
        // Closing native PiP is an explicit end, not a request for invisible
        // fallback. An unavailable/failed PiP can hand its live session off.
        if(!isFinishing()&&!enteredPictureInPicture&&ready&&(backgroundSession!=null||documentSession==null)&&prepareBackgroundSession(false)){
            if (controls != null) controls.closeFileBrowser();
            captureBackgroundSession();backgroundSession.detach(this);backgroundSession.setBackground(true);
            backgroundSession.signaling=signaling;
            if(signaling!=null){signaling.setListener(backgroundSession);signaling=null;}
            mainHandler.removeCallbacks(presenceTick);recentPresence.setConnected(false,android.os.SystemClock.elapsedRealtime());announcementInbox.setConnected(false);
            cancelDisplayResolutionTimeout();if(displayResolutions.pending)displayResolutions.expire(displayResolutions.requested.id);
            cancelVideoSettingsTimeout();if(videoSettings.pending)videoSettings.expire(videoSettings.requestId);
            resetRemoteVersionCheck();if(disconnectDialog!=null)disconnectDialog.dismiss();
        }else if(documentSession==null||documentSession!=session||isFinishing()){if(session!=null)end(isFinishing()?"":L10n.tr("远程窗口已关闭，或后台保活未能启动，会话已结束"));stopSignaling();}
        super.onStop();}
    @Override protected void onDestroy(){
        if (terminalOverlay != null) { terminalOverlay.destroy(); terminalOverlay = null; }
        if (isFinishing()) RemoteSessionService.releaseSsh(this);
        SshHostEditorDialog.setPemImportRequester(null);
        appUpdateInstaller.close();
        if (clipboardDialog != null) clipboardDialog.dismiss();
        if (Build.VERSION.SDK_INT>=35) unregisterReceiver(systemAppearance);
        releaseKeys();
        getSystemService(InputManager.class).unregisterInputDeviceListener(inputDevices);
        getSystemService(android.net.ConnectivityManager.class).unregisterNetworkCallback(signalingNetwork);dismissPrivacyUnlockDialog();mainHandler.removeCallbacks(documentTimeout);documentSession=null;documentToSave=null;appUpdates.setEnabled(false);pageHost.finish();resetRemoteVersionCheck();cancelVideoSettingsTimeout();cancelDisplayResolutionTimeout();previews.removeListener(previewChanged);if(privacyDialog!=null)privacyDialog.dismiss();if(previewDialog!=null)previewDialog.dismiss();announcementInbox.close();if(disconnectDialog!=null)disconnectDialog.dismiss();if(passwordDialog!=null)passwordDialog.dismiss();if(progressDialog!=null)progressDialog.dismiss();
        if(connectionDialog!=null)connectionDialog.dismiss();
        boolean retained=!isFinishing()&&backgroundSession!=null&&!backgroundSession.ended&&RemoteSessionService.current()==backgroundSession;
        if(backgroundSession!=null){
            backgroundSession.detach(this);
            if(!retained)backgroundSession.finish("");
        }
        if(!retained){if(uuSession!=null){uuSession.close();uuSession=null;}if(session!=null)session.close();stopSignaling();}else{if(uuSession!=null){uuSession.close();uuSession=null;}mainHandler.removeCallbacks(presenceTick);session=signaling=null;}
        super.onDestroy();}
}
