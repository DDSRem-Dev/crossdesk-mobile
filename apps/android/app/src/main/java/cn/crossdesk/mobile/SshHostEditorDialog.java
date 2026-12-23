package cn.crossdesk.mobile;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;

/**
 * Glacier Mist modal editor for standalone SSH hosts and per-device SSH fallback configurations.
 * Supports smart `ssh -p 2222 user@host` paste parsing, AndroidKeyStore-backed secrets,
 * multi-hop ProxyJump, Local `-L` Port Forwarding rules, TOFU fingerprint pinning, and live Test Connection.
 */
final class SshHostEditorDialog {

    interface Callback {
        void onSaved(SshHostStore.HostRecord record);
        default void onDeleted(String hostId) {}
    }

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
    private int selectedShellIndex = 0; // 0 = inherit global, 1..10 = presets, 11 = custom
    private EditText customShellField;
    private boolean preferSsh;
    private boolean autoFallback;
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
        dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(LiquidGlass.auroraPage(LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO));

        // Top Navigation Bar
        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(14), dp(12), dp(14), dp(12));

        TextView cancelBtn = LiquidGlass.secondaryButton(activity, "取消", true, () -> dialog.dismiss());
        bar.addView(cancelBtn, new LinearLayout.LayoutParams(-2, dp(36)));

        String titleText = !linkedDeviceId.isEmpty() ? "SSH 终端通道配置"
                : (existing == null ? "添加纯终端 SSH 主机" : "编辑 SSH 主机");
        TextView titleView = new TextView(activity);
        titleView.setText(titleText);
        titleView.setTextColor(LiquidGlass.INK_PRIMARY);
        titleView.setGravity(Gravity.CENTER);
        LiquidGlass.applyHeadline(titleView, 16f, true);
        bar.addView(titleView, new LinearLayout.LayoutParams(0, -2, 1));

        TextView saveBtn = LiquidGlass.primaryButton(activity, "保存", true, null);
        bar.addView(saveBtn, new LinearLayout.LayoutParams(-2, dp(36)));
        root.addView(bar);

        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(16), dp(6), dp(16), dp(28));
        scroll.addView(form);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        // Linked device banner
        if (!linkedDeviceId.isEmpty()) {
            LinearLayout card = sectionCard(form, "绑定主机");
            TextView devLbl = new TextView(activity);
            devLbl.setText((linkedDeviceName.isEmpty() ? linkedDeviceId : linkedDeviceName) + " · " + linkedDeviceId);
            devLbl.setTextColor(LiquidGlass.INK_PRIMARY);
            LiquidGlass.applyMono(devLbl, 12.5f, false);
            card.addView(devLbl);

            LinearLayout prefRow = new LinearLayout(activity);
            prefRow.setOrientation(LinearLayout.HORIZONTAL);
            prefRow.setGravity(Gravity.CENTER_VERTICAL);
            prefRow.setPadding(0, dp(10), 0, 0);
            TextView prefTxt = new TextView(activity);
            prefTxt.setText("优先走 SSH 通道（带 SFTP / 端口转发）");
            prefTxt.setTextColor(LiquidGlass.INK_PRIMARY);
            prefTxt.setTextSize(13.5f);
            prefRow.addView(prefTxt, new LinearLayout.LayoutParams(0, -2, 1));
            LiquidGlass.GlassSwitch prefSw = new LiquidGlass.GlassSwitch(activity);
            prefSw.setChecked(preferSsh, false, false);
            prefRow.addView(prefSw);
            card.addView(prefRow);

            LinearLayout fbRow = new LinearLayout(activity);
            fbRow.setOrientation(LinearLayout.HORIZONTAL);
            fbRow.setGravity(Gravity.CENTER_VERTICAL);
            fbRow.setPadding(0, dp(10), 0, 0);
            TextView fbTxt = new TextView(activity);
            fbTxt.setText("P2P 免 SSH 不可达时自动回退至 SSH");
            fbTxt.setTextColor(LiquidGlass.INK_PRIMARY);
            fbTxt.setTextSize(13.5f);
            fbRow.addView(fbTxt, new LinearLayout.LayoutParams(0, -2, 1));
            LiquidGlass.GlassSwitch fbSw = new LiquidGlass.GlassSwitch(activity);
            fbSw.setChecked(autoFallback, false, false);
            fbSw.setOnCheckedChangeListener((sw, checked) -> autoFallback = checked);
            fbRow.addView(fbSw);
            fbRow.setVisibility(preferSsh ? View.GONE : View.VISIBLE);
            card.addView(fbRow);

            prefSw.setOnCheckedChangeListener((sw, checked) -> {
                preferSsh = checked;
                fbRow.setVisibility(checked ? View.GONE : View.VISIBLE);
            });
        }

        // Quick parse card
        LinearLayout parseCard = sectionCard(form, "快速解析");
        LinearLayout parseRow = new LinearLayout(activity);
        parseRow.setOrientation(LinearLayout.HORIZONTAL);
        parseRow.setGravity(Gravity.CENTER_VERTICAL);
        EditText parseInput = inputField("粘贴 ssh -p 2222 user@host", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, true);
        parseRow.addView(parseInput, new LinearLayout.LayoutParams(0, dp(42), 1));
        TextView parseBtn = LiquidGlass.secondaryButton(activity, "识别", true, null);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(-2, dp(38));
        pbLp.setMarginStart(dp(8));
        parseRow.addView(parseBtn, pbLp);
        parseCard.addView(parseRow);

        // Connection Info
        LinearLayout connCard = sectionCard(form, "连接信息");
        EditText nameField = inputField("备注名称（如 生产网关）", InputType.TYPE_CLASS_TEXT, false);
        nameField.setText(existing != null ? existing.name
                : (!linkedDeviceName.isEmpty() ? linkedDeviceName + " SSH" : ""));
        addLabeled(connCard, "名称", nameField);

        EditText hostField = inputField("主机 IP 或域名", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, true);
        hostField.setText(existing != null ? existing.host : "");
        addLabeled(connCard, "主机", hostField);

        EditText portField = inputField("22", InputType.TYPE_CLASS_NUMBER, true);
        portField.setText(String.valueOf(existing != null ? existing.port : 22));
        addLabeled(connCard, "端口", portField);

        EditText userField = inputField("root", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, true);
        userField.setText(existing != null ? existing.username : "root");
        addLabeled(connCard, "用户名", userField);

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
                }
            } catch (Exception ignored) {}
        });

        // Authentication
        LinearLayout authCard = sectionCard(form, "身份凭据（AndroidKeyStore 硬件加密）");
        int authIdx = "private_key".equals(authKind) ? 1 : ("keyboard_interactive".equals(authKind) ? 2 : 0);
        LinearLayout passwordBox = new LinearLayout(activity);
        passwordBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout keyBox = new LinearLayout(activity);
        keyBox.setOrientation(LinearLayout.VERTICAL);

        SegmentedControl authSeg = new SegmentedControl(new MobileUi(activity), new String[]{"密码", "私钥 PEM", "2FA"}, authIdx, true, idx -> {
            authKind = idx == 1 ? "private_key" : (idx == 2 ? "keyboard_interactive" : "password");
            passwordBox.setVisibility(idx == 1 ? View.GONE : View.VISIBLE);
            keyBox.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
        });
        authCard.addView(authSeg, new LinearLayout.LayoutParams(-1, -2));

        EditText pwdField = inputField("SSH 登录密码", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, false);
        pwdField.setTransformationMethod(PasswordTransformationMethod.getInstance());
        if (existing != null) pwdField.setText(store.loadSecret(recordId, "password"));
        addLabeled(passwordBox, "密码", pwdField);
        authCard.addView(passwordBox);

        EditText pemField = inputField("-----BEGIN OPENSSH PRIVATE KEY-----", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, true);
        pemField.setSingleLine(false);
        pemField.setMinLines(4);
        pemField.setMaxLines(8);
        pemField.setGravity(Gravity.TOP | Gravity.START);
        if (existing != null) pemField.setText(store.loadSecret(recordId, "pem"));
        addLabeled(keyBox, "私钥 PEM 内容", pemField);

        EditText passField = inputField("私钥口令（未加密留空）", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, false);
        passField.setTransformationMethod(PasswordTransformationMethod.getInstance());
        if (existing != null) passField.setText(store.loadSecret(recordId, "passphrase"));
        addLabeled(keyBox, "口令", passField);
        authCard.addView(keyBox);

        passwordBox.setVisibility(authIdx == 1 ? View.GONE : View.VISIBLE);
        keyBox.setVisibility(authIdx == 1 ? View.VISIBLE : View.GONE);

        // ProxyJump, Default Shell & Startup Command
        LinearLayout advCard = sectionCard(form, "默认 Shell、跳板机与启动命令");
        List<String> shellLabels = new ArrayList<>();
        shellLabels.add("跟随全局设置 (" + SshHostStore.shellShortLabel(store.getDefaultTerminalShell()) + ")");
        for (String lbl : SshHostStore.SHELL_PRESET_LABELS) shellLabels.add(lbl);
        String existingShell = existing != null && existing.preferredShell != null
                ? existing.preferredShell.trim() : "";
        if (existingShell.isEmpty()) {
            selectedShellIndex = 0;
        } else {
            selectedShellIndex = SshHostStore.shellPresetIndex(existingShell) + 1;
        }
        Spinner shellSpinner = new Spinner(activity);
        ArrayAdapter<String> shellAdapter = new ArrayAdapter<>(activity, android.R.layout.simple_spinner_dropdown_item, shellLabels);
        shellSpinner.setAdapter(shellAdapter);
        shellSpinner.setSelection(selectedShellIndex);
        addLabeled(advCard, "默认 Shell", shellSpinner);

        customShellField = inputField("如 pwsh -NoProfile 或 /opt/homebrew/bin/fish -l", InputType.TYPE_CLASS_TEXT, true);
        if (selectedShellIndex == SshHostStore.SHELL_CUSTOM_INDEX + 1) {
            customShellField.setText(existingShell);
        }
        LinearLayout customShellWrap = new LinearLayout(activity);
        customShellWrap.setOrientation(LinearLayout.VERTICAL);
        addLabeled(customShellWrap, "自定义 Shell", customShellField);
        customShellWrap.setVisibility(selectedShellIndex == SshHostStore.SHELL_CUSTOM_INDEX + 1 ? View.VISIBLE : View.GONE);
        advCard.addView(customShellWrap, new LinearLayout.LayoutParams(-1, -2));

        shellSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                selectedShellIndex = pos;
                customShellWrap.setVisibility(pos == SshHostStore.SHELL_CUSTOM_INDEX + 1 ? View.VISIBLE : View.GONE);
            }
            public void onNothingSelected(AdapterView<?> parent) {}
        });

        List<SshHostStore.HostRecord> jumpCandidates = new ArrayList<>();
        List<String> jumpLabels = new ArrayList<>();
        jumpLabels.add("直连（不使用跳板机）");
        int selectedJumpIdx = 0;
        for (SshHostStore.HostRecord h : store.standaloneHosts()) {
            if (!h.id.equals(recordId)) {
                jumpCandidates.add(h);
                jumpLabels.add(h.displayName() + " (" + h.endpointSummary() + ")");
                if (h.id.equals(jumpHostId)) selectedJumpIdx = jumpCandidates.size();
            }
        }
        Spinner jumpSpinner = new Spinner(activity);
        ArrayAdapter<String> jumpAdapter = new ArrayAdapter<>(activity, android.R.layout.simple_spinner_dropdown_item, jumpLabels);
        jumpSpinner.setAdapter(jumpAdapter);
        jumpSpinner.setSelection(selectedJumpIdx);
        jumpSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                jumpHostId = pos == 0 ? "" : jumpCandidates.get(pos - 1).id;
            }
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        addLabeled(advCard, "跳板机", jumpSpinner);

        EditText cmdField = inputField("如 tmux attach || tmux new -s main", InputType.TYPE_CLASS_TEXT, true);
        cmdField.setText(existing != null ? existing.startupCommand : "");
        addLabeled(advCard, "启动命令", cmdField);

        // Local -L Port Forwards
        LinearLayout pfCard = sectionCard(form, "本地端口转发 (-L)");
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
                TextView del = LiquidGlass.secondaryButton(activity, "移除", true, () -> {
                    portForwards.remove(r);
                    renderPf[0].run();
                });
                row.addView(del, new LinearLayout.LayoutParams(-2, dp(30)));
                pfListHost.addView(row);
            }
        };
        renderPf[0].run();

        LinearLayout pfAddRow = new LinearLayout(activity);
        pfAddRow.setOrientation(LinearLayout.HORIZONTAL);
        pfAddRow.setPadding(0, dp(8), 0, 0);
        EditText lpField = inputField("本地端口", InputType.TYPE_CLASS_NUMBER, true);
        lpField.setText("1455");
        EditText rhField = inputField("远端主机", InputType.TYPE_CLASS_TEXT, true);
        rhField.setText("127.0.0.1");
        EditText rpField = inputField("端口", InputType.TYPE_CLASS_NUMBER, true);
        rpField.setText("1455");
        pfAddRow.addView(lpField, new LinearLayout.LayoutParams(0, dp(40), 1));
        pfAddRow.addView(rhField, new LinearLayout.LayoutParams(0, dp(40), 1.4f));
        pfAddRow.addView(rpField, new LinearLayout.LayoutParams(0, dp(40), 1));
        pfCard.addView(pfAddRow);

        LinearLayout pfBtns = new LinearLayout(activity);
        pfBtns.setOrientation(LinearLayout.HORIZONTAL);
        pfBtns.setPadding(0, dp(8), 0, 0);
        TextView addPfBtn = LiquidGlass.secondaryButton(activity, "添加转发规则", true, () -> {
            try {
                int lp = Integer.parseInt(lpField.getText().toString().trim());
                int rp = Integer.parseInt(rpField.getText().toString().trim());
                String rh = rhField.getText().toString().trim();
                if (lp >= 1 && lp <= 65535 && rp >= 1 && rp <= 65535 && !rh.isEmpty()) {
                    SshHostStore.PortForwardRule r = new SshHostStore.PortForwardRule();
                    r.localPort = lp;
                    r.remoteHost = rh;
                    r.remotePort = rp;
                    portForwards.add(r);
                    renderPf[0].run();
                }
            } catch (Exception ignored) {}
        });
        TextView oauthBtn = LiquidGlass.secondaryButton(activity, "+ OAuth 1455", true, () -> {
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

        // TOFU Fingerprint & Live Connection Test
        LinearLayout testCard = sectionCard(form, "TOFU 指纹与连通性测试");
        TextView fpText = new TextView(activity);
        fpText.setTextColor(LiquidGlass.ACCENT_EMERALD);
        LiquidGlass.applyMono(fpText, 11f, false);
        fpText.setVisibility(pinnedFingerprint.isEmpty() ? View.GONE : View.VISIBLE);
        fpText.setText("已固定指纹: " + pinnedFingerprint);
        testCard.addView(fpText);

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
            if (draft.host.isEmpty() || draft.username.isEmpty()) {
                testResultView.setVisibility(View.VISIBLE);
                testResultView.setTextColor(LiquidGlass.ACCENT_CORAL);
                testResultView.setText("请先填写主机地址与用户名");
                return;
            }
            testResultView.setVisibility(View.VISIBLE);
            testResultView.setTextColor(LiquidGlass.INK_SECONDARY);
            testResultView.setText("正在测试 SSH 握手与认证…");
            tofuPromptBox.setVisibility(View.GONE);
            String cfgJson = store.buildConnectConfigJson(
                    draft, pwdField.getText().toString(), pemField.getText().toString(),
                    passField.getText().toString(), acceptFpHolder[0], 80, 24);
            Executors.newSingleThreadExecutor().execute(() -> {
                String resStr = UuSshNative.testSsh(cfgJson);
                main.post(() -> {
                    try {
                        JSONObject res = new JSONObject(resStr);
                        if (res.optBoolean("ok")) {
                            String fp = res.optString("fingerprintSha256", "");
                            if (!fp.isEmpty()) {
                                pinnedFingerprint = fp;
                                fpText.setText("已固定指纹: " + fp);
                                fpText.setVisibility(View.VISIBLE);
                            }
                            testResultView.setTextColor(LiquidGlass.ACCENT_EMERALD);
                            testResultView.setText("✓ 连接与认证成功 · 延迟 " + res.optInt("latencyMs") + " ms (" + res.optString("algorithm") + ")");
                        } else if (res.has("hostKeyPrompt")) {
                            JSONObject p = res.getJSONObject("hostKeyPrompt");
                            boolean changed = p.optBoolean("isChanged");
                            String fp = p.optString("fingerprintSha256");
                            testResultView.setTextColor(changed ? LiquidGlass.ACCENT_CORAL : LiquidGlass.ACCENT_AMBER);
                            testResultView.setText(changed ? "⚠ 主机公钥指纹发生变化！" : "首次连接，请核对主机 SHA-256 指纹：");
                            tofuPromptBox.removeAllViews();
                            TextView fLbl = new TextView(activity);
                            fLbl.setText(p.optString("algorithm") + " · " + fp);
                            fLbl.setTextColor(LiquidGlass.INK_PRIMARY);
                            LiquidGlass.applyMono(fLbl, 11f, false);
                            tofuPromptBox.addView(fLbl);
                            TextView trustBtn = LiquidGlass.primaryButton(activity, "信任此指纹并重测", true, () -> {
                                pinnedFingerprint = fp;
                                acceptFpHolder[0] = fp;
                                fpText.setText("已固定指纹: " + fp);
                                fpText.setVisibility(View.VISIBLE);
                                runTest[0].run();
                            });
                            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(-2, dp(34));
                            tLp.topMargin = dp(8);
                            tofuPromptBox.addView(trustBtn, tLp);
                            tofuPromptBox.setVisibility(View.VISIBLE);
                        } else {
                            testResultView.setTextColor(LiquidGlass.ACCENT_CORAL);
                            testResultView.setText("✕ " + res.optString("error", "连接失败"));
                        }
                    } catch (Exception e) {
                        testResultView.setTextColor(LiquidGlass.ACCENT_CORAL);
                        testResultView.setText("测试失败: " + e.getMessage());
                    }
                });
            });
        };

        TextView testBtn = LiquidGlass.secondaryButton(activity, "测试连接", false, () -> {
            acceptFpHolder[0] = "";
            runTest[0].run();
        });
        LinearLayout.LayoutParams tbLp = new LinearLayout.LayoutParams(-1, dp(42));
        tbLp.topMargin = dp(10);
        testCard.addView(testBtn, tbLp);

        if (existing != null) {
            TextView delBtn = LiquidGlass.secondaryButton(activity, "删除此 SSH 配置", false, () -> {
                store.deleteHost(recordId);
                dialog.dismiss();
                if (callback != null) callback.onDeleted(recordId);
            });
            delBtn.setTextColor(LiquidGlass.ACCENT_CORAL);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(-1, dp(42));
            dLp.topMargin = dp(16);
            form.addView(delBtn, dLp);
        }

        saveBtn.setOnClickListener(v -> {
            SshHostStore.HostRecord draft = buildDraft(nameField, hostField, portField, userField, cmdField);
            if (draft.host.isEmpty() || draft.username.isEmpty() || draft.port < 1 || draft.port > 65535) {
                testResultView.setVisibility(View.VISIBLE);
                testResultView.setTextColor(LiquidGlass.ACCENT_CORAL);
                testResultView.setText("请填写有效的主机地址、端口 (1–65535) 与用户名");
                return;
            }
            store.upsertHost(
                    draft,
                    "private_key".equals(authKind) ? "" : pwdField.getText().toString(),
                    "private_key".equals(authKind) ? pemField.getText().toString() : "",
                    "private_key".equals(authKind) ? passField.getText().toString() : ""
            );
            dialog.dismiss();
            if (callback != null) callback.onSaved(draft);
        });

        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.show();
    }

    private SshHostStore.HostRecord buildDraft(EditText nameField, EditText hostField, EditText portField,
                                               EditText userField, EditText cmdField) {
        SshHostStore.HostRecord r = new SshHostStore.HostRecord();
        r.id = recordId;
        r.name = nameField.getText().toString().trim();
        r.host = hostField.getText().toString().trim();
        try { r.port = Integer.parseInt(portField.getText().toString().trim()); }
        catch (Exception e) { r.port = 22; }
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
        parent.addView(field, new LinearLayout.LayoutParams(-1, field instanceof EditText && !((EditText) field).isSingleLine() ? -2 : dp(42)));
    }
}
