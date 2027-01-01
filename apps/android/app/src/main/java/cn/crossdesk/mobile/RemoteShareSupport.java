package cn.crossdesk.mobile;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.Insets;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Base64;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeWriter;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Unified Cross-Platform Remote Share Protocol (Desktop + iOS + Android),
 * Multi-Server Saved List (4A), ZXing QR Generator & Camera2/Gallery QR Scanner (1A).
 */
final class RemoteShareSupport {
    static final int DEFAULT_SIGNAL_PORT = 9099;
    static final String OFFICIAL_HOST = "api.crossdesk.cn";

    private RemoteShareSupport() {}

    static final class Payload {
        String remoteId = "";
        String deviceName = "";
        String password = "";
        String serverHost = "";   // Empty => official server
        int serverPort = DEFAULT_SIGNAL_PORT;
        boolean viewOnly = false;
        String rawToken = "";

        boolean isSelfHosted() { return serverHost != null && !serverHost.isEmpty(); }
        boolean isLan() { return remoteId != null && remoteId.contains(":"); }
        int effectiveServerPort() { return (serverPort >= 1 && serverPort <= 65535) ? serverPort : DEFAULT_SIGNAL_PORT; }

        String effectiveHost() { return isSelfHosted() ? serverHost : OFFICIAL_HOST; }
        String endpointKey() { return effectiveHost() + ":" + effectiveServerPort(); }

        String formattedId() {
            if (!isLan() && remoteId.length() == 9 && remoteId.matches("\\d{9}")) {
                return remoteId.substring(0, 3) + " " + remoteId.substring(3, 6) + " " + remoteId.substring(6, 9);
            }
            return remoteId;
        }

        String serverDisplayName() {
            if (!isSelfHosted()) return L10n.tr("官方服务器");
            return serverHost + ":" + effectiveServerPort();
        }
    }

    static String normalizeId(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.contains(":")) return trimmed;
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c >= '0' && c <= '9') digits.append(c);
            else if (!Character.isWhitespace(c) && c != '-') return trimmed;
        }
        return digits.toString();
    }

    private static boolean hasControlChars(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 32 || c == 127) return true;
        }
        return false;
    }

    static String encodeUri(Payload p) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("id", normalizeId(p.remoteId));
            String name = p.deviceName == null ? "" : p.deviceName.trim();
            if (!name.isEmpty()) obj.put("n", name.length() > 64 ? name.substring(0, 64) : name);
            if (p.password != null && !p.password.isEmpty()) obj.put("pw", p.password);
            String host = p.serverHost == null ? "" : p.serverHost.trim();
            if (!host.isEmpty() && !OFFICIAL_HOST.equalsIgnoreCase(host)) {
                obj.put("s", host);
                if (p.effectiveServerPort() != DEFAULT_SIGNAL_PORT) obj.put("pt", p.effectiveServerPort());
            }
            if (p.viewOnly) obj.put("vo", 1);
            byte[] bytes = obj.toString().getBytes(StandardCharsets.UTF_8);
            String b64 = Base64.encodeToString(bytes, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
            return "crossdesk://connect?v=1&p=" + b64;
        } catch (Exception e) {
            return "";
        }
    }

    static String formatShareCard(Payload p) {
        String uri = encodeUri(p);
        String devLine = (p.deviceName == null || p.deviceName.trim().isEmpty())
                ? p.formattedId()
                : (p.deviceName.trim() + "（" + p.formattedId() + "）");
        String pwdNote = (p.password != null && !p.password.isEmpty())
                ? L10n.tr("含访问密码") : L10n.tr("连接时输入密码");
        return L10n.tr("CrossDesk 远控分享") + "\n"
                + L10n.tr("设备：") + devLine + "\n"
                + L10n.tr("节点：") + p.serverDisplayName() + " · " + pwdNote + "\n"
                + L10n.tr("口令：") + uri + "\n"
                + L10n.tr("复制整段内容打开 CrossDesk 即可一键连接");
    }

    static Payload extractAndParse(String text) {
        if (text == null || text.isEmpty() || text.length() > 8192) return null;
        String lower = text.toLowerCase(Locale.ROOT);
        String needle = "crossdesk://connect?";
        int start = lower.indexOf(needle);
        if (start < 0) return null;
        int qStart = start + needle.length();
        int end = qStart;
        while (end < text.length()) {
            char c = text.charAt(end);
            if (Character.isWhitespace(c) || c == '"' || c == '\'' || c == '>' || c == ')' || c == ']') break;
            end++;
        }
        String query = text.substring(qStart, end);
        String token = "";
        for (String part : query.split("&")) {
            if (part.startsWith("p=") && part.length() > 2) {
                token = part.substring(2);
                break;
            }
        }
        if (token.isEmpty() || token.length() > 2048) return null;
        try {
            byte[] decoded = Base64.decode(token, Base64.URL_SAFE | Base64.NO_WRAP);
            JSONObject json = new JSONObject(new String(decoded, StandardCharsets.UTF_8));
            String id = normalizeId(json.optString("id", ""));
            if (id.isEmpty() || hasControlChars(id)) return null;
            boolean isNineDigits = id.length() == 9 && id.matches("\\d{9}");
            boolean isLan = id.contains(":") && id.length() >= 3;
            if (!isNineDigits && !isLan) return null;

            Payload out = new Payload();
            out.remoteId = id;
            out.rawToken = token;
            String n = json.optString("n", "").trim();
            if (!hasControlChars(n)) out.deviceName = n.length() > 64 ? n.substring(0, 64) : n;
            String pw = json.optString("pw", "");
            if (!hasControlChars(pw) && pw.length() <= 64) out.password = pw;
            String s = json.optString("s", "").trim();
            if (!s.isEmpty() && s.length() <= 253 && !hasControlChars(s) && !OFFICIAL_HOST.equalsIgnoreCase(s)) {
                out.serverHost = s;
                int pt = json.optInt("pt", DEFAULT_SIGNAL_PORT);
                out.serverPort = (pt >= 1 && pt <= 65535) ? pt : DEFAULT_SIGNAL_PORT;
            }
            Object vo = json.opt("vo");
            if (vo instanceof Boolean) out.viewOnly = (Boolean) vo;
            else if (vo instanceof Number) out.viewOnly = ((Number) vo).intValue() != 0;
            return out;
        } catch (Exception ignored) {
            return null;
        }
    }

    // -------------------------------------------------------------------------
    // Multi-Server Saved List (4A)
    // -------------------------------------------------------------------------
    static final class SavedServer {
        String name;
        String host;
        int port;

        SavedServer(String name, String host, int port) {
            this.name = (name == null || name.trim().isEmpty()) ? host : name.trim();
            this.host = host.trim();
            this.port = port;
        }

        String endpointKey() { return host + ":" + port; }
    }

    static final class SavedServerStore {
        private static final String KEY = "saved_signal_servers_v1";

        static List<SavedServer> load(SharedPreferences prefs, String activeHost, int activePort) {
            List<SavedServer> list = new ArrayList<>();
            try {
                JSONArray arr = new JSONArray(prefs.getString(KEY, "[]"));
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String h = o.optString("host", "").trim();
                    int p = o.optInt("port", DEFAULT_SIGNAL_PORT);
                    String n = o.optString("name", h).trim();
                    if (!h.isEmpty() && p >= 1 && p <= 65535 && !OFFICIAL_HOST.equalsIgnoreCase(h)) {
                        list.add(new SavedServer(n, h, p));
                    }
                }
            } catch (Exception ignored) {}

            // Auto-migrate active custom server into saved list if missing
            if (activeHost != null && !activeHost.isEmpty() && !OFFICIAL_HOST.equalsIgnoreCase(activeHost)) {
                boolean exists = false;
                for (SavedServer s : list) {
                    if (s.host.equalsIgnoreCase(activeHost) && s.port == activePort) { exists = true; break; }
                }
                if (!exists) {
                    list.add(0, new SavedServer(activeHost, activeHost, activePort));
                    save(prefs, list);
                }
            }
            return list;
        }

        static void save(SharedPreferences prefs, List<SavedServer> list) {
            try {
                JSONArray arr = new JSONArray();
                for (SavedServer s : list) {
                    JSONObject o = new JSONObject();
                    o.put("name", s.name);
                    o.put("host", s.host);
                    o.put("port", s.port);
                    arr.put(o);
                }
                prefs.edit().putString(KEY, arr.toString()).apply();
            } catch (Exception ignored) {}
        }

        static void upsert(SharedPreferences prefs, String name, String host, int port) {
            if (host == null || host.trim().isEmpty() || OFFICIAL_HOST.equalsIgnoreCase(host.trim())) return;
            List<SavedServer> list = load(prefs, null, DEFAULT_SIGNAL_PORT);
            String cleanHost = host.trim();
            boolean updated = false;
            for (SavedServer s : list) {
                if (s.host.equalsIgnoreCase(cleanHost) && s.port == port) {
                    if (name != null && !name.trim().isEmpty()) s.name = name.trim();
                    updated = true;
                    break;
                }
            }
            if (!updated) list.add(new SavedServer(name, cleanHost, port));
            save(prefs, list);
        }

        static void remove(SharedPreferences prefs, String host, int port) {
            List<SavedServer> list = load(prefs, null, DEFAULT_SIGNAL_PORT);
            list.removeIf(s -> s.host.equalsIgnoreCase(host) && s.port == port);
            save(prefs, list);
        }
    }

    // -------------------------------------------------------------------------
    // ZXing QR Generation & Bitmap Decoding (1A)
    // -------------------------------------------------------------------------
    static Bitmap generateQrBitmap(String text, int sizePx) {
        try {
            QRCodeWriter writer = new QRCodeWriter();
            BitMatrix matrix = writer.encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx);
            int w = matrix.getWidth();
            int h = matrix.getHeight();
            int[] pixels = new int[w * h];
            for (int y = 0; y < h; y++) {
                int rowOffset = y * w;
                for (int x = 0; x < w; x++) {
                    pixels[rowOffset + x] = matrix.get(x, y) ? 0xFF111827 : Color.WHITE;
                }
            }
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bmp.setPixels(pixels, 0, w, 0, 0, w, h);
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }

    static String decodeQrFromBitmap(Bitmap bmp) {
        if (bmp == null) return null;
        try {
            int w = bmp.getWidth();
            int h = bmp.getHeight();
            // Scale down very large gallery images for fast decoding
            if (Math.max(w, h) > 1200) {
                float scale = 1200f / Math.max(w, h);
                bmp = Bitmap.createScaledBitmap(bmp, Math.max(1, Math.round(w * scale)),
                        Math.max(1, Math.round(h * scale)), true);
                w = bmp.getWidth();
                h = bmp.getHeight();
            }
            int[] pixels = new int[w * h];
            bmp.getPixels(pixels, 0, w, 0, 0, w, h);
            RGBLuminanceSource src = new RGBLuminanceSource(w, h, pixels);
            BinaryBitmap bin = new BinaryBitmap(new HybridBinarizer(src));
            MultiFormatReader reader = new MultiFormatReader();
            Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
            hints.put(DecodeHintType.POSSIBLE_FORMATS, Collections.singletonList(BarcodeFormat.QR_CODE));
            hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
            reader.setHints(hints);
            Result res = reader.decodeWithState(bin);
            return res != null ? res.getText() : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    // -------------------------------------------------------------------------
    // Fullscreen Camera2 Live QR Scanner Dialog + Gallery Pick Fallback (1A)
    // -------------------------------------------------------------------------
    static final class QrScannerDialog {
        interface Listener {
            void onQrDecoded(String text);
            void onPickFromGallery();
        }

        private final Activity activity;
        private final Listener listener;
        private final Handler main = new Handler(Looper.getMainLooper());
        private Dialog dialog;
        private HandlerThread camThread;
        private Handler camHandler;
        private CameraDevice cameraDevice;
        private CameraCaptureSession captureSession;
        private ImageReader imageReader;
        private volatile boolean delivered = false;
        private long lastDecodeMs = 0;
        private final MultiFormatReader qrReader = new MultiFormatReader();

        QrScannerDialog(Activity activity, Listener listener) {
            this.activity = activity;
            this.listener = listener;
            Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
            hints.put(DecodeHintType.POSSIBLE_FORMATS, Collections.singletonList(BarcodeFormat.QR_CODE));
            qrReader.setHints(hints);
        }

        private int dp(float v) { return UuTheme.dp(activity, v); }

        void show() {
            dialog = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

            FrameLayout root = new FrameLayout(activity);
            root.setBackgroundColor(Color.BLACK);

            TextureView textureView = new TextureView(activity);
            root.addView(textureView, new FrameLayout.LayoutParams(-1, -1));

            // Centered viewfinder reticle
            LinearLayout centerBox = new LinearLayout(activity);
            centerBox.setOrientation(LinearLayout.VERTICAL);
            centerBox.setGravity(Gravity.CENTER);
            View reticle = new View(activity);
            GradientDrawable retBg = new GradientDrawable();
            retBg.setCornerRadius(dp(20));
            retBg.setColor(Color.TRANSPARENT);
            retBg.setStroke(dp(2.5f), 0xE6FFFFFF);
            reticle.setBackground(retBg);
            centerBox.addView(reticle, new LinearLayout.LayoutParams(dp(232), dp(232)));

            TextView hintTv = new TextView(activity);
            hintTv.setText(L10n.tr("对准电脑端 CrossDesk 分享二维码"));
            hintTv.setTextColor(Color.WHITE);
            hintTv.setTextSize(13.5f);
            hintTv.setGravity(Gravity.CENTER);
            hintTv.setPadding(dp(14), dp(7), dp(14), dp(7));
            GradientDrawable hBg = new GradientDrawable();
            hBg.setCornerRadius(dp(999));
            hBg.setColor(0x88000000);
            hintTv.setBackground(hBg);
            LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(-2, -2);
            hLp.topMargin = dp(18);
            centerBox.addView(hintTv, hLp);
            root.addView(centerBox, new FrameLayout.LayoutParams(-1, -1));

            // Top bar
            LinearLayout topBar = new LinearLayout(activity);
            topBar.setOrientation(LinearLayout.HORIZONTAL);
            topBar.setGravity(Gravity.CENTER_VERTICAL);
            topBar.setPadding(dp(14), dp(12), dp(14), dp(12));
            TextView closeBtn = LiquidGlass.secondaryButton(activity, L10n.tr("关闭"), true, this::dismiss);
            topBar.addView(closeBtn, new LinearLayout.LayoutParams(-2, dp(36)));
            TextView titleTv = new TextView(activity);
            titleTv.setText(L10n.tr("扫码连接"));
            titleTv.setTextColor(Color.WHITE);
            titleTv.setGravity(Gravity.CENTER);
            LiquidGlass.applyHeadline(titleTv, 16f, true);
            topBar.addView(titleTv, new LinearLayout.LayoutParams(0, -2, 1));
            View spacer = new View(activity);
            topBar.addView(spacer, new LinearLayout.LayoutParams(dp(56), dp(36)));
            root.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

            // Bottom gallery fallback button
            TextView galleryBtn = LiquidGlass.primaryButton(activity, L10n.tr("从相册选择二维码图片"), true, () -> {
                dismiss();
                if (listener != null) listener.onPickFromGallery();
            });
            FrameLayout.LayoutParams gLp = new FrameLayout.LayoutParams(-2, dp(42), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            gLp.bottomMargin = dp(36);
            root.addView(galleryBtn, gLp);

            root.setOnApplyWindowInsetsListener((v, insets) -> {
                if (Build.VERSION.SDK_INT >= 30) {
                    Insets sys = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    topBar.setPadding(dp(14) + sys.left, dp(12) + sys.top, dp(14) + sys.right, dp(12));
                    gLp.bottomMargin = dp(32) + sys.bottom;
                    return WindowInsets.CONSUMED;
                }
                return insets;
            });

            dialog.setOnDismissListener(d -> closeCamera());
            dialog.setContentView(root);
            Window w = dialog.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
                w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
                if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false);
                w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
                w.setStatusBarColor(Color.TRANSPARENT);
                w.setNavigationBarColor(Color.TRANSPARENT);
            }
            dialog.show();

            if (activity.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                hintTv.setText(L10n.tr("未授予相机权限，请点击下方从相册选择二维码"));
                return;
            }

            textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                    openCamera(surface, hintTv);
                }
                public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {}
                public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) { closeCamera(); return true; }
                public void onSurfaceTextureUpdated(SurfaceTexture surface) {}
            });
            if (textureView.isAvailable()) {
                openCamera(textureView.getSurfaceTexture(), hintTv);
            }
        }

        void dismiss() {
            closeCamera();
            if (dialog != null && dialog.isShowing()) dialog.dismiss();
        }

        private void openCamera(SurfaceTexture surfaceTexture, TextView hintTv) {
            try {
                CameraManager cm = (CameraManager) activity.getSystemService(Context.CAMERA_SERVICE);
                if (cm == null) { hintTv.setText(L10n.tr("摄像头不可用，可从相册选择二维码")); return; }
                String camId = null;
                for (String id : cm.getCameraIdList()) {
                    Integer facing = cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
                    if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) { camId = id; break; }
                }
                if (camId == null && cm.getCameraIdList().length > 0) camId = cm.getCameraIdList()[0];
                if (camId == null) { hintTv.setText(L10n.tr("当前设备无可用摄像头，可从相册选择二维码")); return; }

                camThread = new HandlerThread("CrossDeskQrCam");
                camThread.start();
                camHandler = new Handler(camThread.getLooper());

                imageReader = ImageReader.newInstance(640, 480, ImageFormat.YUV_420_888, 2);
                imageReader.setOnImageAvailableListener(reader -> {
                    Image img = null;
                    try {
                        img = reader.acquireLatestImage();
                        if (img == null || delivered) return;
                        long now = System.currentTimeMillis();
                        if (now - lastDecodeMs < 180) return;
                        lastDecodeMs = now;
                        Image.Plane yPlane = img.getPlanes()[0];
                        ByteBuffer buf = yPlane.getBuffer();
                        int w = img.getWidth();
                        int h = img.getHeight();
                        int rowStride = yPlane.getRowStride();
                        byte[] yBytes = new byte[w * h];
                        if (rowStride == w) {
                            buf.get(yBytes);
                        } else {
                            byte[] row = new byte[rowStride];
                            for (int r = 0; r < h; r++) {
                                int toRead = Math.min(rowStride, buf.remaining());
                                buf.get(row, 0, toRead);
                                System.arraycopy(row, 0, yBytes, r * w, Math.min(w, toRead));
                            }
                        }
                        PlanarYUVLuminanceSource src = new PlanarYUVLuminanceSource(yBytes, w, h, 0, 0, w, h, false);
                        Result res = qrReader.decodeWithState(new BinaryBitmap(new HybridBinarizer(src)));
                        if (res != null && res.getText() != null && !res.getText().isEmpty()) {
                            delivered = true;
                            String text = res.getText();
                            main.post(() -> {
                                dismiss();
                                if (listener != null) listener.onQrDecoded(text);
                            });
                        }
                    } catch (Exception ignored) {
                    } finally {
                        qrReader.reset();
                        if (img != null) img.close();
                    }
                }, camHandler);

                cm.openCamera(camId, new CameraDevice.StateCallback() {
                    public void onOpened(CameraDevice camera) {
                        cameraDevice = camera;
                        try {
                            surfaceTexture.setDefaultBufferSize(1280, 720);
                            Surface previewSurface = new Surface(surfaceTexture);
                            Surface readerSurface = imageReader.getSurface();
                            CaptureRequest.Builder req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                            req.addTarget(previewSurface);
                            req.addTarget(readerSurface);
                            req.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                            camera.createCaptureSession(Arrays.asList(previewSurface, readerSurface),
                                    new CameraCaptureSession.StateCallback() {
                                        public void onConfigured(CameraCaptureSession session) {
                                            captureSession = session;
                                            try { session.setRepeatingRequest(req.build(), null, camHandler); }
                                            catch (Exception ignored) {}
                                        }
                                        public void onConfigureFailed(CameraCaptureSession session) {}
                                    }, camHandler);
                        } catch (Exception e) {
                            main.post(() -> hintTv.setText(L10n.tr("相机预览初始化失败，可从相册选择二维码")));
                        }
                    }
                    public void onDisconnected(CameraDevice camera) { camera.close(); }
                    public void onError(CameraDevice camera, int error) {
                        camera.close();
                        main.post(() -> hintTv.setText(L10n.tr("相机不可用，可点击下方从相册选择二维码")));
                    }
                }, camHandler);
            } catch (SecurityException se) {
                hintTv.setText(L10n.tr("未授予相机权限，请点击下方从相册选择二维码"));
            } catch (Exception e) {
                hintTv.setText(L10n.tr("相机不可用，可点击下方从相册选择二维码"));
            }
        }

        private void closeCamera() {
            try { if (captureSession != null) { captureSession.close(); captureSession = null; } } catch (Exception ignored) {}
            try { if (cameraDevice != null) { cameraDevice.close(); cameraDevice = null; } } catch (Exception ignored) {}
            try { if (imageReader != null) { imageReader.close(); imageReader = null; } } catch (Exception ignored) {}
            if (camThread != null) { camThread.quitSafely(); camThread = null; camHandler = null; }
        }
    }
}
