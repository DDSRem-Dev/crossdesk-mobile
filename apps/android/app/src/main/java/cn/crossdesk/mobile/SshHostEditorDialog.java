package cn.crossdesk.mobile;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.method.HideReturnsTransformationMethod;
import android.text.method.PasswordTransformationMethod;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Glacier Mist modal editor for standalone SSH hosts and per-device SSH fallback configurations.
 * Edge-to-edge targetSdk 36 insets, GlassDialog pickers (zero white native Spinners),
 * password/passphrase eye toggles, top-visible inline validation, TOFU reset, and delete confirmation.
 */
final class SshHostEditorDialog {

    interface Callback {
        void onSaved(SshHostStore.HostRecord record);
        default void onDeleted(String hostId) {}
    }

    interface PemImportRequester {
        void requestPemFile(java.util.function.Consumer<String> onPemLoaded);
    }

    private static PemImportRequester pemImportRequester;
    static void setPemImportRequester(PemImportRequester requester) {
        pemImportRequester = requester;
    }

    private static final ExecutorService IO_POOL = Executors.newFixedThreadPool(2);

    private final Activity activity;
    private final SshHostStore store;
    private final SshHostStore.HostRecord existing;
    private final String linkedDeviceId;
    private final String linkedDeviceName;
    private final Callback callback;
    private final Handler main = new Handler(Looper.getMainLooper());

    private Dialog dialog;
    private String recordId;
    private String authKind;
    private String jumpHostId;
    private String pinnedFingerprint;
    private int selectedShellIndex = 0; // 0 = inherit global, 1..N = presets, N+1 = custom
    private EditText customShellField;
    private boolean preferSsh;
    private boolean autoFallback;
    private boolean showPassword = false;
    private boolean showPassphrase = false;
    private final List<SshHostStore.PortForwardRule> portForwards = new ArrayList<>();

    SshHostEditorDialog(Activity activity, SshHostStore.HostRecord existing,
                        String linkedDeviceId, String linkedDeviceName, Callback callback) {
        this.activity = activity;
        this.store = SshHostStore.get(activity);
        this.existing = existing;
        this.linkedDeviceId = linkedDeviceId != null ? linkedDeviceId
                : (existing != null ? existing.linkedDeviceId : "");
        this.linkedDeviceName = linkedDeviceName != null ? linkedDeviceName : "";
        this.callback = callback;

        this.recordId = existing != null ? existing.id : java.util.UUID.randomUUID().toString();
        this.authKind = existing != null ? existing.authKind : "password";
        this.jumpHostId = existing != null ? existing.jumpHostId : "";
        this.pinnedFingerprint = existing != null ? existing.pinnedFingerprintSha256 : "";
        this.preferSsh = existing != null && existing.preferSsh;
        this.autoFallback = existing == null || existing.autoFallback;
        if (existing != null) this.portForwards.addAll(existing.portForwards);
    }

    private int dp(float v) { return UuTheme.dp(activity, v); }

    void show() {
        dialog = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(LiquidGlass.auroraPage(LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO));

        // Edge-to-edge insets for Android 15/16 (targetSdk 36)
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets sys = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout()
                        | WindowInsets.Type.ime());
                v.setPadding(sys.left, sys.top, sys.right, sys.bottom);
                return WindowInsets.CONSUMED;
            } else {
                v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
                return insets.consumeSystemWindowInsets();
            }
        });

        // Centered max-width container so wide tablets/landscape match MainActivity formPage
        int screenW = activity.getResources().getDisplayMetrics().widthPixels;
        int maxContentW = dp(680);
        int sidePad = screenW > maxContentW ? (screenW - maxContentW) / 2 : 0;

        // Top Navigation Bar
        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(14) + sidePad, dp(10), dp(14) + sidePad, dp(10));

        TextView cancelBtn = LiquidGlass.secondaryButton(activity, L10n.tr("取消"), true, () -> dialog.dismiss());
        bar.addView(cancelBtn, new LinearLayout.LayoutParams(-2, dp(36)));

        String titleText = !linkedDeviceId.isEmpty() ? L10n.tr("SSH 终端通道配置")
                : (existing == null ? L10n.tr("添加纯终端 SSH 主机") : L10n.tr("编辑 SSH 主机"));
        TextView titleView = new TextView(activity);
        titleView.setText(titleText);
        titleView.setTextColor(LiquidGlass.INK_PRIMARY);
        titleView.setGravity(Gravity.CENTER);
        LiquidGlass.applyHeadline(titleView, 16f, true);
        bar.addView(titleView, new LinearLayout.LayoutParams(0, -2, 1));

        TextView saveBtn = LiquidGlass.primaryButton(activity, L10n.tr("保存"), true, null);
        bar.addView(saveBtn, new LinearLayout.LayoutParams(-2, dp(36)));
        root.addView(bar);

        // Always-visible top error / status banner so validation errors are never hidden offscreen
        TextView topBanner = new TextView(activity);
        topBanner.setTextColor(LiquidGlass.ACCENT_CORAL);
        topBanner.setTextSize(12.5f);
        topBanner.setPadding(dp(16) + sidePad, dp(6), dp(16) + sidePad, dp(6));
        topBanner.setVisibility(View.GONE);
        root.addView(topBanner, new LinearLayout.LayoutParams(-1, -2));

        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(16) + sidePad, dp(4), dp(16) + sidePad, dp(28));
        scroll.addView(form);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        // Linked device banner
        if (!linkedDeviceId.isEmpty()) {
            LinearLayout card = sectionCard(form, L10n.tr("绑定主机"));
            TextView devLbl = new TextView(activity);
            devLbl.setText((linkedDeviceName.isEmpty() ? linkedDeviceId : linkedDeviceName) + " · " + linkedDeviceId);
            devLbl.setTextColor(LiquidGlass.INK_PRIMARY);
            LiquidGlass.applyMono(devLbl, 12.5f, false);
            card.addView(devLbl);

            TextView policyLbl = new TextView(activity);
            policyLbl.setText(L10n.tr("终端通道策略"));
            policyLbl.setTextColor(LiquidGlass.INK_SECONDARY);
            policyLbl.setTextSize(12f);
            policyLbl.setPadding(0, dp(10), 0, dp(6));
            card.addView(policyLbl);

            int initialPolicy = preferSsh ? 2 : (autoFallback ? 0 : 1);
            SegmentedControl policySeg = new SegmentedControl(
                    new MobileUi(activity),
                    new String[]{L10n.tr("优先 P2P"), L10n.tr("仅 P2P"), L10n.tr("优先 SSH")},
                    initialPolicy, true, idx -> {
                        if (idx == 0) {
                            preferSsh = false;
                            autoFallback = true;
                        } else if (idx == 1) {
                            preferSsh = false;
                            autoFallback = false;
                        } else {
                            preferSsh = true;
                            autoFallback = true;
                        }
                    });
            card.addView(policySeg, new LinearLayout.LayoutParams(-1, -2));

            TextView policyHint = new TextView(activity);
            policyHint.setText(L10n.tr("「优先 P2P」会在免 SSH 不可达时自动回退至此 SSH 通道；「优先 SSH」将直接连接此 SSH（带 SFTP / 端口转发）。"));
            policyHint.setTextColor(LiquidGlass.INK_TERTIARY);
            policyHint.setTextSize(11.5f);
            policyHint.setPadding(0, dp(6), 0, 0);
            card.addView(policyHint);
        }

        // Quick parse card
        LinearLayout parseCard = sectionCard(form, L10n.tr("快速解析"));
        LinearLayout parseRow = new LinearLayout(activity);
        parseRow.setOrientation(LinearLayout.HORIZONTAL);
        parseRow.setGravity(Gravity.CENTER_VERTICAL);
        EditText parseInput = inputField(L10n.tr("粘贴 ssh -p 2222 user@host"), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, true);
        parseRow.addView(parseInput, new LinearLayout.LayoutParams(0, dp(42), 1));
        TextView parseBtn = LiquidGlass.secondaryButton(activity, L10n.tr("识别"), true, null);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(-2, dp(38));
        pbLp.setMarginStart(dp(8));
        parseRow.addView(parseBtn, pbLp);
        parseCard.addView(parseRow);

        // Connection Info
        LinearLayout connCard = sectionCard(form, L10n.tr("连接信息"));
        EditText nameField = inputField(L10n.tr("备注名称（如 生产网关）"), InputType.TYPE_CLASS_TEXT, false);
        nameField.setText(existing != null ? existing.name
                : (!linkedDeviceName.isEmpty() ? linkedDeviceName + " SSH" : ""));
        addLabeled(connCard, L10n.tr("名称"), nameField);

        EditText hostField = inputField(L10n.tr("主机 IP 或域名"), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, true);
        hostField.setText(existing != null ? existing.host : "");
        addLabeled(connCard, L10n.tr("主机"), hostField);

        EditText portField = inputField("22", InputType.TYPE_CLASS_NUMBER, true);
        portField.setText(String.valueOf(existing != null ? existing.port : 22));
        addLabeled(connCard, L10n.tr("端口"), portField);

        EditText userField = inputField("root", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, true);
        userField.setText(existing != null ? existing.username : "root");
        addLabeled(connCard, L10n.tr("用户名"), userField);

        parseBtn.setOnClickListener(v -> {
            String raw = parseInput.getText().toString().trim();
            if (raw.isEmpty()) return;
            try {
                JSONObject parsed = new JSONObject(UuSshNative.parseQuickTarget(raw));
                if (parsed.optBoolean("ok")) {
                    String h = parsed.optString("host", "");
                    String u = parsed.optString("username", "");
                    int p = parsed.optInt("port", 22);
                    if (!h.isEmpty()) hostField.setText(h);
                    if (!u.isEmpty()) userField.setText(u);
                    if (p > 0) portField.setText(String.valueOf(p));
                    if (nameField.getText().toString().trim().isEmpty() && !h.isEmpty()) nameField.setText(h);
                    parseInput.setText("");
                    topBanner.setVisibility(View.GONE);
                    Toast.makeText(activity, L10n.tr("已自动填充主机信息"), Toast.LENGTH_SHORT).show();
                } else {
                    topBanner.setText(L10n.tr("无法解析，请使用 user@host:port 或 ssh -p 22 user@host 格式"));
                    topBanner.setVisibility(View.VISIBLE);
                }
            } catch (Exception ignored) {}
        });

        // Authentication (with password & passphrase visibility toggles)
        LinearLayout authCard = sectionCard(form, L10n.tr("身份凭据（AndroidKeyStore 硬件加密）"));
        int authIdx = "private_key".equals(authKind) ? 1 : ("keyboard_interactive".equals(authKind) ? 2 : 0);
        LinearLayout passwordBox = new LinearLayout(activity);
        passwordBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout keyBox = new LinearLayout(activity);
        keyBox.setOrientation(LinearLayout.VERTICAL);

        SegmentedControl authSeg = new SegmentedControl(new MobileUi(activity), new String[]{L10n.tr("密码"), L10n.tr("私钥 PEM"), "2FA"}, authIdx, true, idx -> {
            authKind = idx == 1 ? "private_key" : (idx == 2 ? "keyboard_interactive" : "password");
            passwordBox.setVisibility(idx == 1 ? View.GONE : View.VISIBLE);
            keyBox.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
        });
        authCard.addView(authSeg, new LinearLayout.LayoutParams(-1, -2));

        EditText pwdField = inputField(L10n.tr("SSH 登录密码（2FA 模式留空则连接时输入）"),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, false);
        pwdField.setTransformationMethod(PasswordTransformationMethod.getInstance());
        if (existing != null) pwdField.setText(store.loadSecret(recordId, "password"));
        addLabeled(passwordBox, L10n.tr("密码"), wrapWithEyeToggle(pwdField, false));
        authCard.addView(passwordBox);

        EditText pemField = inputField("-----BEGIN OPENSSH PRIVATE KEY-----",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, true);
        pemField.setSingleLine(false);
        pemField.setMinLines(4);
        pemField.setMaxLines(8);
        pemField.setGravity(Gravity.TOP | Gravity.START);
        if (existing != null) pemField.setText(store.loadSecret(recordId, "pem"));
        if (pemImportRequester != null) {
            LinearLayout pemHdr = new LinearLayout(activity);
            pemHdr.setOrientation(LinearLayout.HORIZONTAL);
            pemHdr.setGravity(Gravity.CENTER_VERTICAL);
            pemHdr.setPadding(0, dp(10), 0, dp(4));
            TextView pemLbl = new TextView(activity);
            pemLbl.setText(L10n.tr("私钥 PEM 内容"));
            pemLbl.setTextColor(LiquidGlass.INK_SECONDARY);
            pemLbl.setTextSize(12f);
            pemHdr.addView(pemLbl, new LinearLayout.LayoutParams(0, -2, 1));
            TextView importPemBtn = LiquidGlass.secondaryButton(activity, L10n.tr("导入私钥文件"), true, () -> {
                PemImportRequester req = pemImportRequester;
                if (req != null) {
                    req.requestPemFile(content -> {
                        if (content != null && !content.trim().isEmpty()) {
                            pemField.setText(content);
                            Toast.makeText(activity, L10n.tr("已导入私钥文件"), Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            });
            pemHdr.addView(importPemBtn, new LinearLayout.LayoutParams(-2, dp(30)));
            keyBox.addView(pemHdr);
            keyBox.addView(pemField, new LinearLayout.LayoutParams(-1, -2));
        } else {
            addLabeled(keyBox, L10n.tr("私钥 PEM 内容"), pemField);
        }

        EditText passField = inputField(L10n.tr("私钥口令（未加密留空）"),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, false);
        passField.setTransformationMethod(PasswordTransformationMethod.getInstance());
        if (existing != null) passField.setText(store.loadSecret(recordId, "passphrase"));
        addLabeled(keyBox, L10n.tr("口令"), wrapWithEyeToggle(passField, true));
        authCard.addView(keyBox);

        passwordBox.setVisibility(authIdx == 1 ? View.GONE : View.VISIBLE);
        keyBox.setVisibility(authIdx == 1 ? View.VISIBLE : View.GONE);

        // Default Shell, ProxyJump & Startup Command (using Glacier Mist pickers — no white native Spinners!)
        LinearLayout advCard = sectionCard(form, L10n.tr("默认 Shell、跳板机与启动命令"));
        List<String> shellLabels = new ArrayList<>();
        shellLabels.add(L10n.format("跟随全局设置 ({0})", SshHostStore.shellShortLabel(store.getDefaultTerminalShell())));
        for (String lbl : SshHostStore.SHELL_PRESET_LABELS) shellLabels.add(L10n.tr(lbl));
        String existingShell = existing != null && existing.preferredShell != null
                ? existing.preferredShell.trim() : "";
        selectedShellIndex = existingShell.isEmpty() ? 0 : (SshHostStore.shellPresetIndex(existingShell) + 1);

        customShellField = inputField(L10n.tr("如 pwsh -NoProfile 或 /opt/homebrew/bin/fish -l"), InputType.TYPE_CLASS_TEXT, true);
        if (selectedShellIndex == SshHostStore.SHELL_CUSTOM_INDEX + 1) {
            customShellField.setText(existingShell);
        }
        LinearLayout customShellWrap = new LinearLayout(activity);
        customShellWrap.setOrientation(LinearLayout.VERTICAL);
        addLabeled(customShellWrap, L10n.tr("自定义 Shell"), customShellField);
        customShellWrap.setVisibility(selectedShellIndex == SshHostStore.SHELL_CUSTOM_INDEX + 1 ? View.VISIBLE : View.GONE);

        TextView[] shellPickerBtn = new TextView[1];
        shellPickerBtn[0] = LiquidGlass.secondaryButton(activity,
                shellLabels.get(Math.min(selectedShellIndex, shellLabels.size() - 1)) + " ▾", true,
                () -> showGlassListPicker(L10n.tr("选择默认 Shell"), shellLabels, selectedShellIndex, pos -> {
                    selectedShellIndex = pos;
                    shellPickerBtn[0].setText(shellLabels.get(pos) + " ▾");
                    customShellWrap.setVisibility(pos == SshHostStore.SHELL_CUSTOM_INDEX + 1 ? View.VISIBLE : View.GONE);
                }));
        shellPickerBtn[0].setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        shellPickerBtn[0].setPadding(dp(12), 0, dp(12), 0);
        addLabeled(advCard, L10n.tr("默认 Shell"), shellPickerBtn[0]);
        advCard.addView(customShellWrap, new LinearLayout.LayoutParams(-1, -2));

        List<SshHostStore.HostRecord> jumpCandidates = new ArrayList<>();
        List<String> jumpLabels = new ArrayList<>();
        jumpLabels.add(L10n.tr("直连（不使用跳板机）"));
        int[] selectedJumpIdx = {0};
        for (SshHostStore.HostRecord h : store.standaloneHosts()) {
            if (!h.id.equals(recordId)) {
                jumpCandidates.add(h);
                jumpLabels.add(h.displayName() + " (" + h.endpointSummary() + ")");
                if (h.id.equals(jumpHostId)) selectedJumpIdx[0] = jumpCandidates.size();
            }
        }
        TextView[] jumpPickerBtn = new TextView[1];
        jumpPickerBtn[0] = LiquidGlass.secondaryButton(activity,
                jumpLabels.get(selectedJumpIdx[0]) + " ▾", true,
                () -> showGlassListPicker(L10n.tr("选择跳板机 (ProxyJump)"), jumpLabels, selectedJumpIdx[0], pos -> {
                    selectedJumpIdx[0] = pos;
                    jumpHostId = pos == 0 ? "" : jumpCandidates.get(pos - 1).id;
                    jumpPickerBtn[0].setText(jumpLabels.get(pos) + " ▾");
                }));
        jumpPickerBtn[0].setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        jumpPickerBtn[0].setPadding(dp(12), 0, dp(12), 0);
        addLabeled(advCard, L10n.tr("跳板机"), jumpPickerBtn[0]);

        EditText cmdField = inputField(L10n.tr("如 tmux attach || tmux new -s main"), InputType.TYPE_CLASS_TEXT, true);
        cmdField.setText(existing != null ? existing.startupCommand : "");
        addLabeled(advCard, L10n.tr("启动命令"), cmdField);

        // Local -L Port Forwards
        LinearLayout pfCard = sectionCard(form, L10n.tr("本地端口转发 (-L)"));
        LinearLayout pfListHost = new LinearLayout(activity);
        pfListHost.setOrientation(LinearLayout.VERTICAL);
        pfCard.addView(pfListHost);
        Runnable[] renderPf = new Runnable[1];
        renderPf[0] = () -> {
            pfListHost.removeAllViews();
            for (SshHostStore.PortForwardRule r : new ArrayList<>(portForwards)) {
                LinearLayout row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, dp(4), 0, dp(4));
                TextView lbl = new TextView(activity);
                lbl.setText((r.label.isEmpty() ? "" : r.label + " · ") + "-L " + r.summary());
                lbl.setTextColor(LiquidGlass.INK_PRIMARY);
                LiquidGlass.applyMono(lbl, 11.5f, false);
                row.addView(lbl, new LinearLayout.LayoutParams(0, -2, 1));
                TextView del = LiquidGlass.secondaryButton(activity, L10n.tr("移除"), true, () -> {
                    portForwards.remove(r);
                    renderPf[0].run();
                });
                row.addView(del, new LinearLayout.LayoutParams(-2, dp(30)));
                pfListHost.addView(row);
            }
        };
        renderPf[0].run();

        EditText pfLabelField = inputField(L10n.tr("转发标签（可选，如 AI CLI OAuth）"), InputType.TYPE_CLASS_TEXT, false);
        LinearLayout.LayoutParams pflLp = new LinearLayout.LayoutParams(-1, dp(38));
        pflLp.topMargin = dp(8);
        pfCard.addView(pfLabelField, pflLp);

        LinearLayout pfHeaderRow = new LinearLayout(activity);
        pfHeaderRow.setOrientation(LinearLayout.HORIZONTAL);
        pfHeaderRow.setPadding(0, dp(8), 0, dp(3));
        String[] pfCols = {L10n.tr("本地端口"), L10n.tr("远端主机"), L10n.tr("远端端口")};
        float[] pfWeights = {1f, 1.4f, 1f};
        for (int ci = 0; ci < 3; ci++) {
            TextView colLbl = new TextView(activity);
            colLbl.setText(pfCols[ci]);
            colLbl.setTextColor(LiquidGlass.INK_SECONDARY);
            colLbl.setTextSize(11f);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, pfWeights[ci]);
            if (ci > 0) clp.setMarginStart(dp(8));
            pfHeaderRow.addView(colLbl, clp);
        }
        pfCard.addView(pfHeaderRow);

        LinearLayout pfAddRow = new LinearLayout(activity);
        pfAddRow.setOrientation(LinearLayout.HORIZONTAL);
        EditText lpField = inputField(L10n.tr("本地如 1455"), InputType.TYPE_CLASS_NUMBER, true);
        EditText rhField = inputField("127.0.0.1", InputType.TYPE_CLASS_TEXT, true);
        rhField.setText("127.0.0.1");
        EditText rpField = inputField(L10n.tr("远端如 1455"), InputType.TYPE_CLASS_NUMBER, true);
        LinearLayout.LayoutParams lpLp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        LinearLayout.LayoutParams rhLp = new LinearLayout.LayoutParams(0, dp(40), 1.4f);
        rhLp.setMarginStart(dp(8));
        LinearLayout.LayoutParams rpLp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        rpLp.setMarginStart(dp(8));
        pfAddRow.addView(lpField, lpLp);
        pfAddRow.addView(rhField, rhLp);
        pfAddRow.addView(rpField, rpLp);
        pfCard.addView(pfAddRow);

        LinearLayout pfBtns = new LinearLayout(activity);
        pfBtns.setOrientation(LinearLayout.HORIZONTAL);
        pfBtns.setPadding(0, dp(8), 0, 0);
        TextView addPfBtn = LiquidGlass.secondaryButton(activity, L10n.tr("添加转发规则"), true, () -> {
            try {
                int lp = Integer.parseInt(lpField.getText().toString().trim());
                int rp = Integer.parseInt(rpField.getText().toString().trim());
                String rh = rhField.getText().toString().trim();
                if (lp >= 1 && lp <= 65535 && rp >= 1 && rp <= 65535 && !rh.isEmpty()) {
                    for (SshHostStore.PortForwardRule existingRule : portForwards) {
                        if (existingRule.localPort == lp) {
                            Toast.makeText(activity, L10n.format("本地端口 {0} 已存在规则", lp), Toast.LENGTH_SHORT).show();
                            return;
                        }
                    }
                    SshHostStore.PortForwardRule r = new SshHostStore.PortForwardRule();
                    r.label = pfLabelField.getText().toString().trim();
                    r.localPort = lp;
                    r.remoteHost = rh;
                    r.remotePort = rp;
                    portForwards.add(r);
                    pfLabelField.setText("");
                    lpField.setText("");
                    rpField.setText("");
                    renderPf[0].run();
                } else {
                    Toast.makeText(activity, L10n.tr("端口必须在 1–65535 之间"), Toast.LENGTH_SHORT).show();
                }
            } catch (Exception ignored) {
                Toast.makeText(activity, L10n.tr("端口格式错误"), Toast.LENGTH_SHORT).show();
            }
        });
        TextView oauthBtn = LiquidGlass.secondaryButton(activity, "+ OAuth 1455", true, () -> {
            for (SshHostStore.PortForwardRule existingRule : portForwards) {
                if (existingRule.localPort == 1455 && existingRule.remotePort == 1455) {
                    Toast.makeText(activity, L10n.tr("已存在本地 1455 OAuth 转发规则"), Toast.LENGTH_SHORT).show();
                    return;
                }
            }
            SshHostStore.PortForwardRule r = new SshHostStore.PortForwardRule();
            r.label = "AI CLI OAuth";
            r.localPort = 1455;
            r.remoteHost = "127.0.0.1";
            r.remotePort = 1455;
            portForwards.add(r);
            renderPf[0].run();
        });
        pfBtns.addView(addPfBtn, new LinearLayout.LayoutParams(-2, dp(34)));
        LinearLayout.LayoutParams obLp = new LinearLayout.LayoutParams(-2, dp(34));
        obLp.setMarginStart(dp(8));
        pfBtns.addView(oauthBtn, obLp);
        pfCard.addView(pfBtns);

        // TOFU Fingerprint (with Reset) & Live Connection Test
        LinearLayout testCard = sectionCard(form, L10n.tr("TOFU 指纹与连通性测试"));
        LinearLayout fpRow = new LinearLayout(activity);
        fpRow.setOrientation(LinearLayout.HORIZONTAL);
        fpRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView fpText = new TextView(activity);
        fpText.setTextColor(LiquidGlass.ACCENT_EMERALD);
        LiquidGlass.applyMono(fpText, 11f, false);
        fpText.setText(L10n.format("已固定指纹: {0}", pinnedFingerprint));
        fpRow.addView(fpText, new LinearLayout.LayoutParams(0, -2, 1));
        TextView resetFpBtn = LiquidGlass.destructiveButton(activity, L10n.tr("重置"), true, () -> {
            pinnedFingerprint = "";
            fpRow.setVisibility(View.GONE);
            Toast.makeText(activity, L10n.tr("已清除固定指纹"), Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams rfLp = new LinearLayout.LayoutParams(-2, dp(28));
        rfLp.setMarginStart(dp(8));
        fpRow.addView(resetFpBtn, rfLp);
        fpRow.setVisibility(pinnedFingerprint.isEmpty() ? View.GONE : View.VISIBLE);
        testCard.addView(fpRow);

        TextView testResultView = new TextView(activity);
        testResultView.setTextSize(12.5f);
        testResultView.setPadding(0, dp(8), 0, 0);
        testResultView.setVisibility(View.GONE);
        testCard.addView(testResultView);

        LinearLayout tofuPromptBox = new LinearLayout(activity);
        tofuPromptBox.setOrientation(LinearLayout.VERTICAL);
        tofuPromptBox.setVisibility(View.GONE);
        tofuPromptBox.setPadding(0, dp(8), 0, 0);
        testCard.addView(tofuPromptBox);

        Runnable[] runTest = new Runnable[1];
        final String[] acceptFpHolder = {""};
        runTest[0] = () -> {
            SshHostStore.HostRecord draft = buildDraft(nameField, hostField, portField, userField, cmdField);
            if (draft.host.isEmpty() || draft.username.isEmpty() || draft.port < 1 || draft.port > 65535) {
                testResultView.setVisibility(View.VISIBLE);
                testResultView.setTextColor(LiquidGlass.ACCENT_CORAL);
                testResultView.setText(L10n.tr("请先填写有效的主机地址、端口与用户名"));
                return;
            }
            testResultView.setVisibility(View.VISIBLE);
            testResultView.setTextColor(LiquidGlass.INK_SECONDARY);
            testResultView.setText(L10n.tr("正在测试 SSH 握手与认证…"));
            tofuPromptBox.setVisibility(View.GONE);
            String cfgJson = store.buildConnectConfigJson(
                    draft, pwdField.getText().toString(), pemField.getText().toString(),
                    passField.getText().toString(), acceptFpHolder[0], 80, 24);
            IO_POOL.execute(() -> {
                String resStr = UuSshNative.testSsh(cfgJson);
                main.post(() -> {
                    if (dialog == null || !dialog.isShowing()) return;
                    try {
                        JSONObject res = new JSONObject(resStr);
                        if (res.optBoolean("ok")) {
                            String fp = res.optString("fingerprintSha256", "");
                            if (!fp.isEmpty()) {
                                pinnedFingerprint = fp;
                                fpText.setText(L10n.format("已固定指纹: {0}", fp));
                                fpRow.setVisibility(View.VISIBLE);
                            }
                            testResultView.setTextColor(LiquidGlass.ACCENT_EMERALD);
                            testResultView.setText(L10n.format("✓ 连接与认证成功 · 延迟 {0} ms ({1})",
                                    res.optInt("latencyMs"), res.optString("algorithm")));
                        } else if (res.has("hostKeyPrompt")) {
                            JSONObject p = res.getJSONObject("hostKeyPrompt");
                            boolean changed = p.optBoolean("isChanged");
                            int jumpHopIdx = p.optInt("jumpHopIndex", -1);
                            String pHost = p.optString("host", "");
                            int pPort = p.optInt("port", 22);
                            String fp = p.optString("fingerprintSha256");
                            String hopTag = jumpHopIdx >= 0 ? (L10n.format("[跳板 #{0} {1}] ", (jumpHopIdx + 1), pHost + ":" + pPort)) : "";
                            testResultView.setTextColor(changed ? LiquidGlass.ACCENT_CORAL : LiquidGlass.ACCENT_AMBER);
                            testResultView.setText(changed ? ("⚠ " + hopTag + L10n.tr("主机公钥指纹发生变化！")) : (hopTag + L10n.tr("首次连接，请核对主机 SHA-256 指纹：")));
                            tofuPromptBox.removeAllViews();
                            TextView fLbl = new TextView(activity);
                            fLbl.setText(p.optString("algorithm") + " · " + fp);
                            fLbl.setTextColor(LiquidGlass.INK_PRIMARY);
                            LiquidGlass.applyMono(fLbl, 11f, false);
                            tofuPromptBox.addView(fLbl);
                            TextView trustBtn = changed
                                    ? LiquidGlass.destructiveButton(activity, L10n.tr("接受风险并重测"), true, () -> {
                                        if (jumpHopIdx >= 0) {
                                            SshHostStore.HostRecord hop = store.findByEndpoint(pHost, pPort);
                                            if (hop != null) store.pinFingerprint(hop.id, fp);
                                        } else {
                                            pinnedFingerprint = fp;
                                            fpText.setText(L10n.format("已固定指纹: {0}", fp));
                                            fpRow.setVisibility(View.VISIBLE);
                                        }
                                        acceptFpHolder[0] = fp;
                                        runTest[0].run();
                                    })
                                    : LiquidGlass.primaryButton(activity, L10n.tr("信任此指纹并重测"), true, () -> {
                                        if (jumpHopIdx >= 0) {
                                            SshHostStore.HostRecord hop = store.findByEndpoint(pHost, pPort);
                                            if (hop != null) store.pinFingerprint(hop.id, fp);
                                        } else {
                                            pinnedFingerprint = fp;
                                            fpText.setText(L10n.format("已固定指纹: {0}", fp));
                                            fpRow.setVisibility(View.VISIBLE);
                                        }
                                        acceptFpHolder[0] = fp;
                                        runTest[0].run();
                                    });
                            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(-2, dp(34));
                            tLp.topMargin = dp(8);
                            tofuPromptBox.addView(trustBtn, tLp);
                            tofuPromptBox.setVisibility(View.VISIBLE);
                        } else {
                            testResultView.setTextColor(LiquidGlass.ACCENT_CORAL);
                            testResultView.setText("✕ " + res.optString("error", L10n.tr("连接失败")));
                        }
                    } catch (Exception e) {
                        testResultView.setTextColor(LiquidGlass.ACCENT_CORAL);
                        testResultView.setText(L10n.format("测试失败: {0}", e.getMessage()));
                    }
                });
            });
        };

        TextView testBtn = LiquidGlass.secondaryButton(activity, L10n.tr("测试连接"), false, () -> {
            acceptFpHolder[0] = "";
            runTest[0].run();
        });
        LinearLayout.LayoutParams tbLp = new LinearLayout.LayoutParams(-1, dp(42));
        tbLp.topMargin = dp(10);
        testCard.addView(testBtn, tbLp);

        if (existing != null) {
            TextView delBtn = LiquidGlass.destructiveButton(activity, L10n.tr("删除此 SSH 配置"), false, () -> {
                new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.WARNING_AMBER)
                        .setTitle(L10n.tr("确认删除 SSH 主机？"))
                        .setMessage(L10n.tr("将同时清除 KeyStore 中加密保存的密码与私钥凭据，此操作不可撤销。"))
                        .setNegative(L10n.tr("取消"), null)
                        .setPositive(L10n.tr("确认删除"), () -> {
                            store.deleteHost(recordId);
                            dialog.dismiss();
                            if (callback != null) callback.onDeleted(recordId);
                        })
                        .show();
            });
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(-1, dp(42));
            dLp.topMargin = dp(16);
            form.addView(delBtn, dLp);
        }

        saveBtn.setOnClickListener(v -> {
            SshHostStore.HostRecord draft = buildDraft(nameField, hostField, portField, userField, cmdField);
            if (draft.host.isEmpty() || draft.username.isEmpty() || draft.port < 1 || draft.port > 65535) {
                topBanner.setText(L10n.tr("请填写有效的主机地址、端口 (1–65535) 与用户名"));
                topBanner.setVisibility(View.VISIBLE);
                scroll.smoothScrollTo(0, 0);
                return;
            }
            // Never wipe previously stored credentials for the inactive auth kind!
            boolean ok = store.upsertHost(
                    draft,
                    "private_key".equals(authKind) ? null : pwdField.getText().toString(),
                    "private_key".equals(authKind) ? pemField.getText().toString() : null,
                    "private_key".equals(authKind) ? passField.getText().toString() : null
            );
            if (!ok) {
                Toast.makeText(activity, L10n.tr("主机已保存，但 KeyStore 凭据加密写入失败"), Toast.LENGTH_LONG).show();
            }
            dialog.dismiss();
            if (callback != null) callback.onSaved(draft);
        });

        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
                    | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
            if (Build.VERSION.SDK_INT >= 30) {
                w.setDecorFitsSystemWindows(false);
            }
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(Color.TRANSPARENT);
        }
        dialog.show();
        if (w != null && Build.VERSION.SDK_INT >= 30 && w.peekDecorView() != null) {
            android.view.WindowInsetsController ic = w.getInsetsController();
            if (ic != null) {
                int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                ic.setSystemBarsAppearance(LiquidGlass.isLightTheme() ? mask : 0, mask);
            }
        }
    }

    private View wrapWithEyeToggle(EditText field, boolean isPassphrase) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(field, new LinearLayout.LayoutParams(0, dp(42), 1));
        TextView[] toggle = new TextView[1];
        toggle[0] = LiquidGlass.secondaryButton(activity, L10n.tr("显示"), true, () -> {
            boolean vis;
            if (isPassphrase) {
                showPassphrase = !showPassphrase;
                vis = showPassphrase;
            } else {
                showPassword = !showPassword;
                vis = showPassword;
            }
            int sel = field.getSelectionEnd();
            field.setTransformationMethod(vis
                    ? HideReturnsTransformationMethod.getInstance()
                    : PasswordTransformationMethod.getInstance());
            if (sel >= 0) field.setSelection(sel);
            toggle[0].setText(vis ? L10n.tr("隐藏") : L10n.tr("显示"));
        });
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, dp(38));
        tlp.setMarginStart(dp(6));
        row.addView(toggle[0], tlp);
        return row;
    }

    private void showGlassListPicker(String title, List<String> labels, int selectedIdx,
                                     java.util.function.IntConsumer onSelect) {
        ScrollView sv = new ScrollView(activity);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        sv.addView(box);
        Dialog[] holder = new Dialog[1];
        for (int i = 0; i < labels.size(); i++) {
            final int idx = i;
            String txt = (idx == selectedIdx ? "✓ " : "") + labels.get(i);
            TextView btn = idx == selectedIdx
                    ? LiquidGlass.primaryButton(activity, txt, true, () -> {
                        if (holder[0] != null) holder[0].dismiss();
                    })
                    : LiquidGlass.secondaryButton(activity, txt, true, () -> {
                        if (holder[0] != null) holder[0].dismiss();
                        onSelect.accept(idx);
                    });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(38));
            if (i > 0) lp.topMargin = dp(6);
            box.addView(btn, lp);
        }
        holder[0] = new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.BRAND_BLUE)
                .setTitle(title)
                .setView(sv)
                .setNegative(L10n.tr("取消"), null)
                .show();
    }

    private SshHostStore.HostRecord buildDraft(EditText nameField, EditText hostField, EditText portField,
                                               EditText userField, EditText cmdField) {
        SshHostStore.HostRecord r = new SshHostStore.HostRecord();
        r.id = recordId;
        r.name = nameField.getText().toString().trim();
        r.host = hostField.getText().toString().trim();
        try { r.port = Integer.parseInt(portField.getText().toString().trim()); }
        catch (Exception e) { r.port = 0; }
        r.username = userField.getText().toString().trim();
        r.authKind = authKind;
        r.linkedDeviceId = linkedDeviceId;
        r.preferSsh = preferSsh;
        r.autoFallback = autoFallback;
        r.pinnedFingerprintSha256 = pinnedFingerprint;
        if (selectedShellIndex <= 0) {
            r.preferredShell = "";
        } else if (selectedShellIndex <= SshHostStore.SHELL_PRESET_VALUES.length) {
            r.preferredShell = SshHostStore.SHELL_PRESET_VALUES[selectedShellIndex - 1];
        } else {
            r.preferredShell = customShellField != null ? customShellField.getText().toString().trim() : "";
        }
        r.startupCommand = cmdField.getText().toString().trim();
        r.jumpHostId = jumpHostId;
        r.favorite = existing != null && existing.favorite;
        r.lastUsedMs = existing != null ? existing.lastUsedMs : 0;
        r.portForwards.addAll(portForwards);
        return r;
    }

    private LinearLayout sectionCard(LinearLayout parent, String title) {
        TextView hdr = new TextView(activity);
        hdr.setText(title);
        hdr.setTextColor(LiquidGlass.INK_SECONDARY);
        LiquidGlass.applyMicro(hdr, 11.5f, true);
        hdr.setPadding(dp(4), dp(12), dp(4), dp(6));
        parent.addView(hdr);

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(LiquidGlass.R_LG));
        bg.setColor(LiquidGlass.INSET_CARD);
        bg.setStroke(Math.max(1, dp(0.75f)), LiquidGlass.CARD_STROKE);
        card.setBackground(bg);
        parent.addView(card, new LinearLayout.LayoutParams(-1, -2));
        return card;
    }

    private EditText inputField(String hint, int inputType, boolean mono) {
        EditText et = new EditText(activity);
        et.setHint(hint);
        et.setInputType(inputType);
        et.setSingleLine(true);
        et.setTextColor(LiquidGlass.INK_PRIMARY);
        et.setHintTextColor(LiquidGlass.INK_TERTIARY);
        et.setPadding(dp(10), dp(8), dp(10), dp(8));
        et.setBackground(LiquidGlass.inputFieldDrawable(activity, LiquidGlass.R_SM, false));
        if (mono) LiquidGlass.applyMono(et, 13f, false);
        else et.setTextSize(14f);
        return et;
    }

    private void addLabeled(LinearLayout parent, String label, View field) {
        TextView lbl = new TextView(activity);
        lbl.setText(label);
        lbl.setTextColor(LiquidGlass.INK_SECONDARY);
        lbl.setTextSize(11.5f);
        lbl.setPadding(0, dp(8), 0, dp(4));
        parent.addView(lbl);
        int h = (field instanceof EditText
                && ((((EditText) field).getInputType() & InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0)) ? -2
                : (field instanceof LinearLayout ? -2 : dp(42));
        parent.addView(field, new LinearLayout.LayoutParams(-1, h));
    }
}
