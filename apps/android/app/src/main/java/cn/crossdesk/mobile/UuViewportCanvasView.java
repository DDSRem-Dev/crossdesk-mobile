package cn.crossdesk.mobile;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.PointerIcon;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * M3 Layer 1 + Layer 2 + Layer 8 Viewport & Peripheral Canvas:
 * - L1: Hardware-decoded SurfaceView positioned strictly at C++ UuViewport (frameLeft, frameTop, frameW, frameH).
 * - L2: Multi-pointer touch capture -> UuNativeEngine, stylus/pen forwarding, local semantic/bitmap cursor,
 *       and draggable/collapsible UU Virtual Mouse panel (L/M/R hold + touchpad + scroll strip).
 * - L8: Physical USB/Bluetooth mouse & trackpad motion, buttons, wheel, and PointerIcon integration.
 */
@SuppressLint("ViewConstructor")
final class UuViewportCanvasView extends FrameLayout implements SurfaceHolder.Callback {
    private static final int NO_MOUSE = Integer.MIN_VALUE;

    private final NativeSession session;
    private final UuNativeEngine engine;
    private final UuPrefs prefs;
    private final Runnable onRemoteFocusInteraction;
    private final Runnable onVirtualMouseClosedByUser;

    private final SurfaceView surfaceView;
    private final TouchAndCursorLayer touchCursorLayer;
    private final VirtualMouseCard virtualMouseCard;

    private int remoteWidth = 1920;
    private int remoteHeight = 1080;
    private int preferredFrameRate = 0;

    private float frameLeft = 0f;
    private float frameTop = 0f;
    private float frameWidth = 1f;
    private float frameHeight = 1f;
    private float cursorX = 0f;
    private float cursorY = 0f;
    private boolean cursorVisible = true;

    private int cursorShape = 0;
    private RemoteCursorBitmap cursorBitmap = null;
    private boolean hasHostCursorPosition = false;

    private boolean pictureInPicture = false;
    private boolean sessionGestureExclusion = true;
    private int hardwarePointerDevice = NO_MOUSE;
    private int heldHardwareButtonsMask = 0;
    private int activePenPointerId = -1;
    private boolean gameMouseCaptureRequested = false;

    private final float[] packedTouches = new float[40];

    UuViewportCanvasView(Context context, NativeSession session, UuNativeEngine engine, UuPrefs prefs,
                         Runnable onRemoteFocusInteraction, Runnable onVirtualMouseClosedByUser) {
        super(context);
        this.session = session;
        this.engine = engine;
        this.prefs = prefs;
        this.onRemoteFocusInteraction = onRemoteFocusInteraction;
        this.onVirtualMouseClosedByUser = onVirtualMouseClosedByUser;

        setBackgroundColor(Color.BLACK);
        setClipChildren(true);

        // Layer 1: Video SurfaceView (explicitly sized & translated, never scaling sibling UI)
        surfaceView = new SurfaceView(context);
        surfaceView.getHolder().addCallback(this);
        addView(surfaceView, new LayoutParams(1, 1, Gravity.TOP | Gravity.LEFT));

        // Layer 2a + 2b + L8: Touch & Physical Mouse Capture + Local Cursor Renderer
        touchCursorLayer = new TouchAndCursorLayer(context);
        addView(touchCursorLayer, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Layer 2c: Floating UU Virtual Mouse Panel
        virtualMouseCard = new VirtualMouseCard(context);
        LayoutParams vmLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.LEFT);
        addView(virtualMouseCard, vmLp);
        virtualMouseCard.setVisibility(prefs.virtualMouseVisible() ? VISIBLE : GONE);
    }

    void applyViewport(float fLeft, float fTop, float fWidth, float fHeight,
                       float cX, float cY, boolean cVisible) {
        this.frameLeft = fLeft;
        this.frameTop = fTop;
        this.frameWidth = Math.max(1f, fWidth);
        this.frameHeight = Math.max(1f, fHeight);
        this.cursorX = cX;
        this.cursorY = cY;
        this.cursorVisible = cVisible;

        int targetW = Math.max(1, Math.round(this.frameWidth));
        int targetH = Math.max(1, Math.round(this.frameHeight));
        ViewGroup.LayoutParams lp = surfaceView.getLayoutParams();
        boolean sizeChanged = (lp.width != targetW || lp.height != targetH);
        if (sizeChanged) {
            lp.width = targetW;
            lp.height = targetH;
            if (isInLayout()) {
                // Defer single layout pass if currently inside onLayout/onSizeChanged (avoids double setLayoutParams).
                surfaceView.post(() -> {
                    ViewGroup.LayoutParams cur = surfaceView.getLayoutParams();
                    int latestW = Math.max(1, Math.round(this.frameWidth));
                    int latestH = Math.max(1, Math.round(this.frameHeight));
                    if (cur != null && (cur.width != latestW || cur.height != latestH
                            || surfaceView.getWidth() != latestW || surfaceView.getHeight() != latestH)) {
                        cur.width = latestW;
                        cur.height = latestH;
                        surfaceView.setLayoutParams(cur);
                    }
                });
            } else {
                surfaceView.setLayoutParams(lp);
            }
        }
        surfaceView.setTranslationX(fLeft);
        surfaceView.setTranslationY(fTop);

        if (virtualMouseCard.getVisibility() == VISIBLE) {
            virtualMouseCard.clampToParent(getWidth(), getHeight());
        }
        touchCursorLayer.invalidate();
    }

    void setRemoteVideoSize(int width, int height) {
        if (width <= 0 || height <= 0) return;
        this.remoteWidth = width;
        this.remoteHeight = height;
    }

    void setCursor(int shape, RemoteCursorBitmap bitmap) {
        if (this.cursorShape == shape && this.cursorBitmap == bitmap) return;
        this.cursorShape = shape;
        this.cursorBitmap = bitmap;
        touchCursorLayer.onCursorAppearanceChanged();
    }

    void setHostCursor(boolean validOnCurrentDisplay, float u, float v) {
        this.hasHostCursorPosition = validOnCurrentDisplay;
        if (validOnCurrentDisplay) {
            engine.syncRemoteCursor(u, v);
        }
        touchCursorLayer.invalidate();
    }

    boolean isGameMouseCaptured() {
        return Build.VERSION.SDK_INT >= 26 && gameMouseCaptureRequested && touchCursorLayer.hasPointerCapture();
    }

    void setPhysicalPointerLock(boolean locked) {
        if (!locked) {
            releaseGameMouseCapture();
            return;
        }
        if (Build.VERSION.SDK_INT < 26 || pictureInPicture || session.isViewOnly()
                || !session.supportsRelativeMouse()) {
            engine.onPhysicalMouseLockChanged(false);
            return;
        }
        gameMouseCaptureRequested = true;
        touchCursorLayer.setFocusable(true);
        touchCursorLayer.setFocusableInTouchMode(true);
        touchCursorLayer.requestFocus();
        if (!touchCursorLayer.hasPointerCapture()) {
            touchCursorLayer.requestPointerCapture();
        } else {
            engine.onPhysicalMouseLockChanged(true);
        }
        touchCursorLayer.invalidate();
    }

    void releaseGameMouseCapture() {
        gameMouseCaptureRequested = false;
        if (Build.VERSION.SDK_INT >= 26 && touchCursorLayer.hasPointerCapture()) {
            touchCursorLayer.releasePointerCapture();
        }
        touchCursorLayer.setFocusable(false);
        touchCursorLayer.setFocusableInTouchMode(false);
        touchCursorLayer.invalidate();
    }

    void handleHardwareRightButtonBack(int deviceId, boolean down) {
        if (pictureInPicture || session.isViewOnly()) {
            if (!down) engine.onPhysicalMouseButton(deviceId, 2, false);
            return;
        }
        if (hardwarePointerDevice != deviceId) {
            hardwarePointerDevice = deviceId;
            touchCursorLayer.updateHardwareIcon();
        }
        engine.onPhysicalMouseButton(deviceId, 2, down);
    }

    void setVirtualMouseVisible(boolean visible) {
        boolean effective = visible && !pictureInPicture && !session.isViewOnly();
        if (!effective && virtualMouseCard.getVisibility() == VISIBLE) {
            virtualMouseCard.releaseAllButtons();
            engine.onVirtualMouseHidden();
        }
        virtualMouseCard.setVisibility(effective ? VISIBLE : GONE);
        if (effective) {
            post(() -> virtualMouseCard.ensureInitialPlacement(getWidth(), getHeight()));
        }
        touchCursorLayer.invalidate();
    }

    void setPictureInPicture(boolean pip) {
        if (this.pictureInPicture == pip) return;
        this.pictureInPicture = pip;
        releaseAllInputs();
        setVirtualMouseVisible(prefs.virtualMouseVisible());
        updateGestureExclusion(getRootWindowInsets());
        touchCursorLayer.invalidate();
    }

    void setSessionGestureExclusion(boolean enabled) {
        this.sessionGestureExclusion = enabled;
        updateGestureExclusion(getRootWindowInsets());
    }

    void setStreamFrameRate(int fps) {
        int preferred = fps > 60 ? fps : 0;
        if (preferred == preferredFrameRate) return;
        preferredFrameRate = preferred;
        Surface s = surfaceView.getHolder().getSurface();
        if (Build.VERSION.SDK_INT >= 30 && s != null && s.isValid()) {
            s.setFrameRate(preferredFrameRate, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);
        }
    }

    Rect pictureInPictureBounds() {
        Rect bounds = new Rect();
        surfaceView.getGlobalVisibleRect(bounds);
        return bounds;
    }

    void capturePreview(Consumer<Bitmap> completion) {
        Surface s = surfaceView.getHolder().getSurface();
        if (!isAttachedToWindow() || s == null || !s.isValid()) {
            completion.accept(null);
            return;
        }
        Bitmap image = Bitmap.createBitmap(RemotePreviewStore.WIDTH, RemotePreviewStore.HEIGHT, Bitmap.Config.ARGB_8888);
        try {
            PixelCopy.request(s, RemoteVideoView.previewCrop(remoteWidth, remoteHeight), image, result -> {
                if (result == PixelCopy.SUCCESS) completion.accept(image);
                else {
                    image.recycle();
                    completion.accept(null);
                }
            }, new Handler(Looper.getMainLooper()));
        } catch (IllegalArgumentException error) {
            image.recycle();
            completion.accept(null);
        }
    }

    void onInputDeviceRemoved(int deviceId) {
        if (hardwarePointerDevice == deviceId) {
            if (gameMouseCaptureRequested) releaseGameMouseCapture();
            hardwarePointerDevice = NO_MOUSE;
            heldHardwareButtonsMask = 0;
            touchCursorLayer.clearTrackpadState();
            touchCursorLayer.updateHardwareIcon();
            touchCursorLayer.invalidate();
        }
        engine.onDeviceDisconnected(deviceId);
    }

    void releaseAllInputs() {
        releaseGameMouseCapture();
        touchCursorLayer.cancelPendingPenAndClicks();
        touchCursorLayer.clearTrackpadState();
        heldHardwareButtonsMask = 0;
        virtualMouseCard.releaseAllButtons();
    }

    boolean forwardGenericMotion(MotionEvent event) {
        return touchCursorLayer.handleGenericMotion(event);
    }

    @Override
    public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        updateGestureExclusion(insets);
        return super.onApplyWindowInsets(insets);
    }

    @SuppressWarnings("deprecation")
    private void updateGestureExclusion(WindowInsets insets) {
        if (Build.VERSION.SDK_INT < 29) return;
        List<Rect> edges = new ArrayList<>(2);
        int width = getWidth();
        int height = getHeight();
        if (sessionGestureExclusion && !pictureInPicture && !session.isViewOnly()
                && insets != null && width > 0 && height > 0) {
            Insets gestures = Build.VERSION.SDK_INT >= 30
                    ? insets.getInsets(WindowInsets.Type.systemGestures())
                    : insets.getSystemGestureInsets();
            int left = gestures.left;
            int right = gestures.right;
            if (left == 0 && right == 0) {
                left = right = Math.min(width / 2, UuTheme.dp(getContext(), 24));
            }
            if (left > 0) edges.add(new Rect(0, 0, Math.min(left, width), height));
            if (right > 0) edges.add(new Rect(Math.max(0, width - right), 0, width, height));
        }
        setSystemGestureExclusionRects(edges);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updateGestureExclusion(getRootWindowInsets());
        if (virtualMouseCard.getVisibility() == VISIBLE) {
            post(() -> virtualMouseCard.clampToParent(w, h));
        }
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        Surface s = holder.getSurface();
        if (Build.VERSION.SDK_INT >= 30 && preferredFrameRate != 0 && s != null && s.isValid()) {
            s.setFrameRate(preferredFrameRate, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);
        }
        session.surface(s);
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        releaseAllInputs();
        session.surface(null);
    }

    private boolean containsInVideoFrame(float px, float py) {
        return px >= frameLeft && px <= frameLeft + frameWidth
                && py >= frameTop && py <= frameTop + frameHeight;
    }

    private float normalizedVideoU(float px) {
        return Math.max(0f, Math.min(1f, (px - frameLeft) / Math.max(1f, frameWidth)));
    }

    private float normalizedVideoV(float py) {
        return Math.max(0f, Math.min(1f, (py - frameTop) / Math.max(1f, frameHeight)));
    }

    // =========================================================================
    // Layer 2a/2b + L8: Touch, Pen, Physical Mouse & Local Cursor Renderer
    // =========================================================================
    private final class TouchAndCursorLayer extends View {
        private static final long PEN_TAP_MS = 180L;
        private static final long MIN_CLICK_MS = 32L;
        private static final int HUAWEI_MIDDLE_BUTTON = 0x100;

        private final Drawable glyph;
        private final int glyphSize;
        private final float density;
        private final float penTapRadius;
        private final float scrollStepPx;
        private final boolean huaweiHonorInput;
        private final Handler layerHandler = new Handler(Looper.getMainLooper());
        private final android.util.SparseArray<PointerIcon> pointerIcons = new android.util.SparseArray<>();

        // Huawei/Honor synthesized wheel & hover middle button compat (#692)
        private final SynthesizedMouseWheel synthesizedWheel;
        private boolean synthesizedWheelInside = false;
        private boolean huaweiHoverMiddleDown = false;
        private int huaweiHoverMiddleDevice = NO_MOUSE;

        // Trackpad buttonless swipe / 2-finger scroll filter (#1027, incl. Huawei/Honor MatePad finger scroll)
        private final float trackpadDragSlop;
        private boolean trackpadSwipeActive = false;
        private int trackpadSwipeDevice = NO_MOUSE;
        private float trackpadPrevFocusX = 0f, trackpadPrevFocusY = 0f;
        private boolean trackpadTwoFingerStarted = false;
        private boolean trackpadFingerPending = false;
        private boolean trackpadFingerScrolling = false;
        private float trackpadDownX = 0f, trackpadDownY = 0f;
        private long trackpadScrollEndTime = -1L;

        // v1.7.13 Pen tap vs native drawing stroke buffer (#1096)
        private boolean nativePenStroke = false;
        private final List<float[]> pendingPen = new ArrayList<>();
        private final Runnable holdPenRunnable = this::startNativePenStroke;
        private long penTapDeadline = 0L;
        private float penDownX = 0f, penDownY = 0f;
        private long nonNativePenDownTime = 0L;
        private Runnable pendingPenCompatRelease = null;

        TouchAndCursorLayer(Context context) {
            super(context);
            setClickable(true);
            setFocusable(false);
            setDefaultFocusHighlightEnabled(false);
            setContentDescription(L10n.tr("远程桌面触控区域"));
            Drawable raw = context.getDrawable(R.drawable.remote_cursor_shapes);
            glyph = raw != null ? raw.mutate() : null;
            density = context.getResources().getDisplayMetrics().density;
            glyphSize = Math.round(15f * density * 48f / 21.5f);
            penTapRadius = 2f * density;
            scrollStepPx = 16f * density;
            trackpadDragSlop = android.view.ViewConfiguration.get(context).getScaledTouchSlop();
            huaweiHonorInput = HuaweiHonorInputCompat.isSupportedDevice();
            synthesizedWheel = new SynthesizedMouseWheel(
                    this,
                    huaweiHonorInput,
                    Math.round(SynthesizedMouseWheel.DEFAULT_STEP_DP * density),
                    this::dispatchReplayedTouch,
                    new SynthesizedMouseWheel.Listener() {
                        @Override
                        public boolean atHardwarePointer(float downX, float downY) {
                            return hardwarePointerDevice != NO_MOUSE
                                    && !session.isViewOnly() && !pictureInPicture
                                    && containsInVideoFrame(downX, downY)
                                    && Math.abs(downX - cursorX) <= 2f * density
                                    && Math.abs(downY - cursorY) <= 2f * density;
                        }

                        @Override
                        public void onConfirmed(float downX, float downY) {
                            synthesizedWheelInside = !session.isViewOnly() && !pictureInPicture
                                    && containsInVideoFrame(downX, downY);
                            if (synthesizedWheelInside && hardwarePointerDevice == NO_MOUSE) {
                                engine.onPhysicalMouseMove(0, downX, downY, false);
                            }
                        }

                        @Override
                        public void onSteps(int steps) {
                            if (!synthesizedWheelInside || session.isViewOnly() || pictureInPicture) return;
                            engine.onPhysicalMouseScroll(Math.max(0, hardwarePointerDevice), 0f, steps);
                        }
                    });
            setOnGenericMotionListener((v, event) -> handleGenericMotion(event));
        }

        void clearTrackpadState() {
            synthesizedWheel.reset();
            trackpadSwipeActive = false;
            trackpadSwipeDevice = NO_MOUSE;
            trackpadTwoFingerStarted = false;
            trackpadFingerPending = false;
            trackpadFingerScrolling = false;
            trackpadScrollEndTime = -1L;
            if (huaweiHoverMiddleDown) {
                huaweiHoverMiddleDown = false;
                engine.onPhysicalMouseButton(huaweiHoverMiddleDevice, 3, false);
                huaweiHoverMiddleDevice = NO_MOUSE;
            }
        }

        void cancelPendingPenAndClicks() {
            if (pendingPenCompatRelease != null) {
                layerHandler.removeCallbacks(pendingPenCompatRelease);
                Runnable r = pendingPenCompatRelease;
                pendingPenCompatRelease = null;
                r.run();
            }
            layerHandler.removeCallbacks(holdPenRunnable);
            pendingPen.clear();
            if (activePenPointerId >= 0) {
                activePenPointerId = -1;
                if (nativePenStroke) {
                    session.touch(new float[0], true);
                }
            }
        }

        @Override
        public boolean onCapturedPointerEvent(MotionEvent event) {
            if (pictureInPicture || session.isViewOnly()) return false;
            int devId = event.getDeviceId();
            if (hardwarePointerDevice != devId) {
                hardwarePointerDevice = devId;
            }
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_MOVE) {
                float dx = event.getAxisValue(MotionEvent.AXIS_RELATIVE_X);
                float dy = event.getAxisValue(MotionEvent.AXIS_RELATIVE_Y);
                if (dx == 0f && dy == 0f) {
                    dx = event.getX();
                    dy = event.getY();
                }
                if (dx != 0f || dy != 0f) {
                    engine.onPhysicalMouseMove(devId, dx, dy, true);
                }
                return true;
            }
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_BUTTON_PRESS) {
                syncHardwareButtons(devId, event.getButtonState(),
                        action == MotionEvent.ACTION_BUTTON_PRESS ? event.getActionButton() : 0, true);
                return true;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_BUTTON_RELEASE || action == MotionEvent.ACTION_CANCEL) {
                int state = (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) ? 0 : event.getButtonState();
                int actBtn = action == MotionEvent.ACTION_BUTTON_RELEASE ? event.getActionButton() : 0;
                syncHardwareButtons(devId, state, actBtn, false);
                return true;
            }
            if (action == MotionEvent.ACTION_SCROLL) {
                engine.onPhysicalMouseScroll(devId,
                        event.getAxisValue(MotionEvent.AXIS_HSCROLL),
                        event.getAxisValue(MotionEvent.AXIS_VSCROLL));
                return true;
            }
            return true;
        }

        @Override
        public void onPointerCaptureChange(boolean hasCapture) {
            super.onPointerCaptureChange(hasCapture);
            gameMouseCaptureRequested = hasCapture;
            engine.onPhysicalMouseLockChanged(hasCapture);
            invalidate();
        }

        void onCursorAppearanceChanged() {
            if (glyph != null) glyph.setLevel(cursorShape);
            updateHardwareIcon();
            invalidate();
        }

        void updateHardwareIcon() {
            if (hardwarePointerDevice == NO_MOUSE || session.isViewOnly()) {
                setPointerIcon(null);
                return;
            }
            setPointerIcon(resolveRemotePointerIcon());
        }

        private PointerIcon resolveRemotePointerIcon() {
            if (cursorBitmap != null && cursorShape != 1) {
                return cursorBitmap.pointerIcon(density);
            }
            PointerIcon cached = pointerIcons.get(cursorShape);
            if (cached != null) return cached;
            PointerIcon created;
            if (cursorShape == 1 || glyph == null) {
                created = PointerIcon.getSystemIcon(getContext(), PointerIcon.TYPE_NULL);
            } else {
                Bitmap pixels = Bitmap.createBitmap(glyphSize, glyphSize, Bitmap.Config.ARGB_8888);
                glyph.setBounds(0, 0, glyphSize, glyphSize);
                glyph.draw(new Canvas(pixels));
                created = PointerIcon.create(pixels, glyphSize / 2f, glyphSize / 2f);
            }
            pointerIcons.put(cursorShape, created);
            return created;
        }

        @Override
        public PointerIcon onResolvePointerIcon(MotionEvent event, int pointerIndex) {
            if (isHardwareMouse(event)) {
                if (!containsInVideoFrame(event.getX(pointerIndex), event.getY(pointerIndex))
                        || session.isViewOnly() || pictureInPicture) {
                    return PointerIcon.getSystemIcon(getContext(), PointerIcon.TYPE_ARROW);
                }
                return resolveRemotePointerIcon();
            }
            return super.onResolvePointerIcon(event, pointerIndex);
        }

        private boolean isHardwareMouse(MotionEvent event) {
            return (event.getPointerCount() > 0 && event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE)
                    || event.isFromSource(InputDevice.SOURCE_MOUSE)
                    || (Build.VERSION.SDK_INT >= 26 && event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE));
        }

        private boolean isStylus(MotionEvent event, int idx) {
            int t = event.getToolType(idx);
            return t == MotionEvent.TOOL_TYPE_STYLUS || t == MotionEvent.TOOL_TYPE_ERASER;
        }

        boolean handleGenericMotion(MotionEvent event) {
            if (pictureInPicture || session.isViewOnly()) return false;
            int action = event.getActionMasked();
            if (Build.VERSION.SDK_INT >= 26 && event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE)) {
                int devId = event.getDeviceId();
                if (action == MotionEvent.ACTION_MOVE) {
                    float dx = event.getAxisValue(MotionEvent.AXIS_RELATIVE_X);
                    float dy = event.getAxisValue(MotionEvent.AXIS_RELATIVE_Y);
                    if (dx != 0f || dy != 0f) {
                        engine.onPhysicalMouseMove(devId, dx, dy, true);
                    }
                } else if (action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_BUTTON_RELEASE) {
                    syncHardwareButtons(devId, event.getButtonState(), event.getActionButton(),
                            action == MotionEvent.ACTION_BUTTON_PRESS);
                } else if (action == MotionEvent.ACTION_SCROLL) {
                    engine.onPhysicalMouseScroll(devId,
                            event.getAxisValue(MotionEvent.AXIS_HSCROLL),
                            event.getAxisValue(MotionEvent.AXIS_VSCROLL));
                }
                return true;
            }
            if (isHardwareMouse(event)) {
                return handleMouseMotion(event);
            }
            if (action == MotionEvent.ACTION_SCROLL) {
                float vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
                float hScroll = event.getAxisValue(MotionEvent.AXIS_HSCROLL);
                if (vScroll != 0f || hScroll != 0f) {
                    engine.onPhysicalMouseScroll(event.getDeviceId(), hScroll, vScroll);
                    return true;
                }
            }
            return false;
        }

        private boolean handleTouchpadScrollFilter(MotionEvent event) {
            int action = event.getActionMasked();
            int devId = event.getDeviceId();
            boolean classified = Build.VERSION.SDK_INT >= 34
                    && event.getClassification() == MotionEvent.CLASSIFICATION_TWO_FINGER_SWIPE;
            if (action == MotionEvent.ACTION_DOWN) {
                if (event.getButtonState() != 0) {
                    trackpadSwipeActive = false;
                    trackpadSwipeDevice = NO_MOUSE;
                    trackpadTwoFingerStarted = false;
                    trackpadFingerPending = false;
                    trackpadFingerScrolling = false;
                    return false;
                }
                if (classified || event.getPointerCount() >= 2) {
                    trackpadSwipeActive = true;
                    trackpadSwipeDevice = devId;
                    trackpadTwoFingerStarted = false;
                    trackpadFingerPending = false;
                    trackpadFingerScrolling = false;
                    return true;
                }
                // Buttonless ACTION_DOWN from a trackpad/mouse must NOT trigger a left-button press.
                trackpadSwipeActive = true;
                trackpadSwipeDevice = devId;
                trackpadTwoFingerStarted = false;
                trackpadDownX = event.getX();
                trackpadDownY = event.getY();
                trackpadPrevFocusX = trackpadDownX;
                trackpadPrevFocusY = trackpadDownY;
                trackpadFingerPending = huaweiHonorInput && HuaweiHonorInputCompat.isTouchpadFinger(event);
                trackpadFingerScrolling = false;
                engine.onPhysicalMouseMove(devId, trackpadDownX, trackpadDownY, false);
                return true;
            }
            if (!trackpadSwipeActive || trackpadSwipeDevice != devId) {
                return false;
            }
            if (event.getButtonState() != 0) {
                // Physical click pressed while finger is on touchpad -> hand back to normal mouse flow.
                trackpadSwipeActive = false;
                trackpadSwipeDevice = NO_MOUSE;
                trackpadTwoFingerStarted = false;
                trackpadFingerPending = false;
                trackpadFingerScrolling = false;
                return false;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                boolean scrolled = action == MotionEvent.ACTION_UP && trackpadFingerScrolling;
                trackpadSwipeActive = false;
                trackpadSwipeDevice = NO_MOUSE;
                trackpadTwoFingerStarted = false;
                trackpadFingerPending = false;
                trackpadFingerScrolling = false;
                if (scrolled) trackpadScrollEndTime = event.getEventTime();
                return true;
            }
            if (!classified && event.getPointerCount() == 1 && action == MotionEvent.ACTION_MOVE
                    && (trackpadFingerPending || trackpadFingerScrolling)) {
                if (trackpadFingerPending) {
                    if (!HuaweiHonorInputCompat.isTouchpadFinger(event)) {
                        trackpadFingerPending = false;
                        return true;
                    }
                    if (Math.hypot(event.getX() - trackpadDownX, event.getY() - trackpadDownY) <= trackpadDragSlop) {
                        return true;
                    }
                    trackpadFingerPending = false;
                    trackpadFingerScrolling = true;
                    trackpadPrevFocusX = trackpadDownX;
                    trackpadPrevFocusY = trackpadDownY;
                }
                float fx = event.getX();
                float fy = event.getY();
                float hNotches = (trackpadPrevFocusX - fx) / scrollStepPx;
                float vNotches = (fy - trackpadPrevFocusY) / scrollStepPx;
                if (hNotches != 0f || vNotches != 0f) {
                    engine.onPhysicalMouseScroll(devId, hNotches, vNotches);
                }
                trackpadPrevFocusX = fx;
                trackpadPrevFocusY = fy;
                return true;
            }
            if (classified && action == MotionEvent.ACTION_MOVE && Build.VERSION.SDK_INT >= 34) {
                float dx = event.getAxisValue(MotionEvent.AXIS_GESTURE_SCROLL_X_DISTANCE);
                float dy = event.getAxisValue(MotionEvent.AXIS_GESTURE_SCROLL_Y_DISTANCE);
                for (int i = 0; i < event.getHistorySize(); i++) {
                    dx += event.getHistoricalAxisValue(MotionEvent.AXIS_GESTURE_SCROLL_X_DISTANCE, i);
                    dy += event.getHistoricalAxisValue(MotionEvent.AXIS_GESTURE_SCROLL_Y_DISTANCE, i);
                }
                if (dx != 0f || dy != 0f) {
                    engine.onPhysicalMouseScroll(devId, dx / scrollStepPx, -dy / scrollStepPx);
                }
                return true;
            }
            if (event.getPointerCount() >= 2 && action != MotionEvent.ACTION_POINTER_UP) {
                float fx = (event.getX(0) + event.getX(1)) * 0.5f;
                float fy = (event.getY(0) + event.getY(1)) * 0.5f;
                if (!trackpadTwoFingerStarted) {
                    trackpadTwoFingerStarted = true;
                } else if (action == MotionEvent.ACTION_MOVE) {
                    float hNotches = (trackpadPrevFocusX - fx) / scrollStepPx;
                    float vNotches = (fy - trackpadPrevFocusY) / scrollStepPx;
                    if (hNotches != 0f || vNotches != 0f) {
                        engine.onPhysicalMouseScroll(devId, hNotches, vNotches);
                    }
                }
                trackpadPrevFocusX = fx;
                trackpadPrevFocusY = fy;
                return true;
            }
            return true;
        }

        private void updateHuaweiHoverMiddle(MotionEvent event) {
            if (!huaweiHonorInput) return;
            int devId = event.getDeviceId();
            if (HuaweiHonorInputCompat.endsHoverPress(event)) {
                if (huaweiHoverMiddleDown && huaweiHoverMiddleDevice == devId) {
                    huaweiHoverMiddleDown = false;
                    huaweiHoverMiddleDevice = NO_MOUSE;
                    engine.onPhysicalMouseButton(devId, 3, false);
                }
                return;
            }
            if (event.isFromSource(InputDevice.SOURCE_MOUSE)
                    && event.getPointerCount() > 0
                    && event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE) {
                boolean pressed = (event.getButtonState() & HUAWEI_MIDDLE_BUTTON) != 0;
                if (pressed && !huaweiHoverMiddleDown && containsInVideoFrame(event.getX(), event.getY())) {
                    huaweiHoverMiddleDown = true;
                    huaweiHoverMiddleDevice = devId;
                    engine.onPhysicalMouseButton(devId, 3, true);
                } else if (!pressed && huaweiHoverMiddleDown && huaweiHoverMiddleDevice == devId) {
                    huaweiHoverMiddleDown = false;
                    huaweiHoverMiddleDevice = NO_MOUSE;
                    engine.onPhysicalMouseButton(devId, 3, false);
                }
            }
        }

        private boolean handleMouseMotion(MotionEvent event) {
            int devId = event.getDeviceId();
            int action = event.getActionMasked();
            if (hardwarePointerDevice != devId) {
                hardwarePointerDevice = devId;
                updateHardwareIcon();
                invalidate();
            }
            updateHuaweiHoverMiddle(event);
            if (trackpadScrollEndTime >= 0L) {
                boolean restored = action == MotionEvent.ACTION_HOVER_MOVE && devId == hardwarePointerDevice
                        && event.getEventTime() == trackpadScrollEndTime
                        && HuaweiHonorInputCompat.isTouchpadFinger(event)
                        && Math.abs(event.getX() - trackpadDownX) <= 1f
                        && Math.abs(event.getY() - trackpadDownY) <= 1f;
                trackpadScrollEndTime = -1L;
                if (restored) return true;
            }
            if (action == MotionEvent.ACTION_SCROLL) {
                engine.onPhysicalMouseScroll(devId,
                        event.getAxisValue(MotionEvent.AXIS_HSCROLL),
                        event.getAxisValue(MotionEvent.AXIS_VSCROLL));
                return true;
            }
            if (handleTouchpadScrollFilter(event)) {
                return true;
            }
            if (action == MotionEvent.ACTION_HOVER_MOVE || action == MotionEvent.ACTION_MOVE) {
                engine.onPhysicalMouseMove(devId, event.getX(), event.getY(), false);
                return true;
            }
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_BUTTON_PRESS) {
                if (engine.getSmartMouseLockState() == 3 && containsInVideoFrame(event.getX(), event.getY())) {
                    engine.onVideoAreaTappedForMouseLock();
                    return true;
                }
                if (onRemoteFocusInteraction != null) onRemoteFocusInteraction.run();
                engine.onPhysicalMouseMove(devId, event.getX(), event.getY(), false);
                syncHardwareButtons(devId, event.getButtonState(),
                        action == MotionEvent.ACTION_BUTTON_PRESS ? event.getActionButton() : 0, true);
                return true;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_BUTTON_RELEASE || action == MotionEvent.ACTION_CANCEL) {
                int state = action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP ? 0 : event.getButtonState();
                int actBtn = action == MotionEvent.ACTION_BUTTON_RELEASE ? event.getActionButton() : 0;
                syncHardwareButtons(devId, state, actBtn, false);
                return true;
            }
            return false;
        }

        private void syncHardwareButtons(int devId, int buttonState, int actionButton, boolean press) {
            int nextMask = buttonState;
            if (press) nextMask |= actionButton;
            else nextMask &= ~actionButton;
            nextMask &= (MotionEvent.BUTTON_PRIMARY | MotionEvent.BUTTON_SECONDARY | MotionEvent.BUTTON_TERTIARY);
            int diff = heldHardwareButtonsMask ^ nextMask;
            heldHardwareButtonsMask = nextMask;
            if ((diff & MotionEvent.BUTTON_PRIMARY) != 0) {
                engine.onPhysicalMouseButton(devId, 1, (nextMask & MotionEvent.BUTTON_PRIMARY) != 0);
            }
            if ((diff & MotionEvent.BUTTON_SECONDARY) != 0) {
                engine.onPhysicalMouseButton(devId, 2, (nextMask & MotionEvent.BUTTON_SECONDARY) != 0);
            }
            if ((diff & MotionEvent.BUTTON_TERTIARY) != 0) {
                engine.onPhysicalMouseButton(devId, 3, (nextMask & MotionEvent.BUTTON_TERTIARY) != 0);
            }
        }

        private void clearPendingPen() {
            layerHandler.removeCallbacks(holdPenRunnable);
            pendingPen.clear();
        }

        private void startNativePenStroke() {
            if (pendingPen.isEmpty()) return;
            if (session.isViewOnly() || !session.supportsNativePen()) {
                clearPendingPen();
                activePenPointerId = -1;
                return;
            }
            if (onRemoteFocusInteraction != null) onRemoteFocusInteraction.run();
            for (float[] sample : pendingPen) {
                session.touch(sample, true);
            }
            clearPendingPen();
        }

        private void finishNonNativePenCompatRelease() {
            if (pendingPenCompatRelease == null) return;
            layerHandler.removeCallbacks(pendingPenCompatRelease);
            Runnable r = pendingPenCompatRelease;
            pendingPenCompatRelease = null;
            r.run();
        }

        private boolean handleStylusTouch(MotionEvent event) {
            int action = event.getActionMasked();
            int actionIdx = event.getActionIndex();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
                if (!isStylus(event, actionIdx)) return false;
                if (session.isViewOnly() || !containsInVideoFrame(event.getX(actionIdx), event.getY(actionIdx))) return true;
                finishNonNativePenCompatRelease();
                clearPendingPen();
                activePenPointerId = event.getPointerId(actionIdx);
                nativePenStroke = session.supportsNativePen();
                if (!nativePenStroke && onRemoteFocusInteraction != null) onRemoteFocusInteraction.run();
                emitPenSample(event, actionIdx, -1, 0);
                return true;
            }
            if (activePenPointerId < 0) return false;
            int idx = event.findPointerIndex(activePenPointerId);
            if (idx < 0 || session.isViewOnly() || (nativePenStroke && !session.supportsNativePen())) {
                cancelPendingPenAndClicks();
                return false;
            }
            if (action == MotionEvent.ACTION_MOVE) {
                for (int h = 0; h < event.getHistorySize(); h++) emitPenSample(event, idx, h, 1);
                emitPenSample(event, idx, -1, 1);
                return true;
            }
            if ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP)
                    && event.getPointerId(actionIdx) == activePenPointerId) {
                if (Build.VERSION.SDK_INT >= 33 && (event.getFlags() & MotionEvent.FLAG_CANCELED) != 0) {
                    cancelPendingPenAndClicks();
                } else {
                    for (int h = 0; h < event.getHistorySize(); h++) emitPenSample(event, idx, h, 1);
                    emitPenSample(event, idx, -1, 2);
                    activePenPointerId = -1;
                }
                return true;
            }
            if (action == MotionEvent.ACTION_CANCEL) {
                cancelPendingPenAndClicks();
                return true;
            }
            return true;
        }

        private void emitPenSample(MotionEvent event, int idx, int history, int phase) {
            boolean current = history < 0;
            float rawX = current ? event.getX(idx) : event.getHistoricalX(idx, history);
            float rawY = current ? event.getY(idx) : event.getHistoricalY(idx, history);
            float u = normalizedVideoU(rawX);
            float v = normalizedVideoV(rawY);
            if (!nativePenStroke) {
                session.pointer(u, v, 0, 0);
                if (phase == 0) {
                    nonNativePenDownTime = android.os.SystemClock.uptimeMillis();
                    session.pointer(u, v, 1, 0);
                } else if (phase == 2) {
                    final float upU = u, upV = v;
                    pendingPenCompatRelease = () -> {
                        pendingPenCompatRelease = null;
                        session.pointer(upU, upV, 2, 0, true);
                    };
                    long deadline = nonNativePenDownTime + MIN_CLICK_MS;
                    if (android.os.SystemClock.uptimeMillis() >= deadline) {
                        finishNonNativePenCompatRelease();
                    } else {
                        layerHandler.postAtTime(pendingPenCompatRelease, deadline);
                    }
                }
                return;
            }
            float rawPressure = current ? event.getPressure(idx) : event.getHistoricalPressure(idx, history);
            float pressure = phase == 2 ? 0f : Math.max(0f, Math.min(1f, rawPressure));
            double tilt = current ? event.getAxisValue(MotionEvent.AXIS_TILT, idx)
                    : event.getHistoricalAxisValue(MotionEvent.AXIS_TILT, idx, history);
            double orient = current ? event.getOrientation(idx) : event.getHistoricalOrientation(idx, history);
            double h = Math.cos(tilt), r = Math.sin(tilt);
            int tiltX = (int) Math.round(Math.toDegrees(Math.atan2(r * Math.sin(orient), h)));
            int tiltY = (int) Math.round(Math.toDegrees(Math.atan2(-r * Math.cos(orient), h)));
            int flags = (event.getButtonState() & MotionEvent.BUTTON_STYLUS_PRIMARY) != 0 ? 1 : 0;
            if (event.getToolType(idx) == MotionEvent.TOOL_TYPE_ERASER) flags |= 2;
            float[] sample = new float[]{0, phase, u, v, pressure,
                    Math.max(-90, Math.min(90, tiltX)),
                    Math.max(-90, Math.min(90, tiltY)), flags};
            if (phase != 0 && pendingPen.isEmpty()) {
                session.touch(sample, true);
                return;
            }
            long time = current ? event.getEventTime() : event.getHistoricalEventTime(history);
            if (phase == 0) {
                penDownX = rawX;
                penDownY = rawY;
                penTapDeadline = time + PEN_TAP_MS;
            }
            boolean moved = Math.hypot(rawX - penDownX, rawY - penDownY) > penTapRadius;
            if (phase == 2 && moved && !pendingPen.isEmpty()) {
                float[] end = pendingPen.get(pendingPen.size() - 1).clone();
                end[1] = 1;
                end[2] = u;
                end[3] = v;
                pendingPen.add(end);
            }
            pendingPen.add(sample);
            if (moved || time >= penTapDeadline || flags != 0
                    || (event.getButtonState() & MotionEvent.BUTTON_STYLUS_SECONDARY) != 0) {
                startNativePenStroke();
            } else if (phase == 0) {
                layerHandler.postAtTime(holdPenRunnable, penTapDeadline);
            } else if (phase == 2) {
                float[] down = pendingPen.get(0);
                clearPendingPen();
                if (onRemoteFocusInteraction != null) onRemoteFocusInteraction.run();
                engine.triggerButtonClick(1, down[2], down[3], false);
            }
        }

        private void dispatchReplayedTouch(MotionEvent event) {
            handleTouchToEngine(event);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (pictureInPicture) return false;
            if (isHardwareMouse(event)) {
                return handleMouseMotion(event);
            }
            if (handleStylusTouch(event)) {
                return true;
            }
            if (synthesizedWheel.onTouchEvent(event)) {
                return true;
            }
            return handleTouchToEngine(event);
        }

        private boolean handleTouchToEngine(MotionEvent event) {
            int masked = event.getActionMasked();
            if (masked == MotionEvent.ACTION_DOWN) {
                if (engine.getSmartMouseLockState() == 3 && containsInVideoFrame(event.getX(), event.getY())) {
                    engine.onVideoAreaTappedForMouseLock();
                    return true;
                }
                if (hardwarePointerDevice != NO_MOUSE) {
                    hardwarePointerDevice = NO_MOUSE;
                    updateHardwareIcon();
                    invalidate();
                }
                if (onRemoteFocusInteraction != null) onRemoteFocusInteraction.run();
            }

            int uuAction;
            switch (masked) {
                case MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> uuAction = 0;
                case MotionEvent.ACTION_MOVE -> uuAction = 1;
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> uuAction = 2;
                case MotionEvent.ACTION_CANCEL -> uuAction = 3;
                default -> {
                    return true;
                }
            }

            int actionIndex = event.getActionIndex();
            int changedId = event.getPointerId(actionIndex);
            int total = Math.min(10, event.getPointerCount());
            for (int i = 0; i < total; i++) {
                int base = i * 4;
                packedTouches[base] = event.getPointerId(i);
                packedTouches[base + 1] = event.getX(i);
                packedTouches[base + 2] = event.getY(i);
                packedTouches[base + 3] = Math.max(0f, Math.min(1f, event.getPressure(i)));
            }
            engine.onTouchEvent(uuAction, changedId, packedTouches, total);
            return true;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (pictureInPicture || hardwarePointerDevice != NO_MOUSE) return;
            if (isGameMouseCaptured() && session.supportsCursorCaptureControl()) return;
            if (!cursorVisible || cursorShape == 1) return;
            boolean showInMode;
            if (session.isViewOnly()) {
                showInMode = hasHostCursorPosition;
            } else {
                int mode = engine.getControlMode();
                showInMode = (mode == UuNativeEngine.MODE_NORMAL_POINTER
                        || mode == UuNativeEngine.MODE_NORMAL_TOUCH
                        || virtualMouseCard.getVisibility() == VISIBLE);
            }
            if (!showInMode) return;

            if (cursorBitmap != null) {
                cursorBitmap.draw(canvas, cursorX, cursorY, density);
                return;
            }
            if (glyph != null) {
                int save = canvas.save();
                canvas.translate(cursorX - glyphSize / 2f, cursorY - glyphSize / 2f);
                glyph.setBounds(0, 0, glyphSize, glyphSize);
                glyph.draw(canvas);
                canvas.restoreToCount(save);
            }
        }
    }

    // =========================================================================
    // Layer 2c: UU Draggable & Collapsible Virtual Mouse Panel
    // =========================================================================
    private final class VirtualMouseCard extends LinearLayout {
        private final LinearLayout bodyContainer;
        private final TextView[] mouseBtns = new TextView[3];
        private final boolean[] btnHeld = new boolean[3];
        private boolean collapsed = false;
        private boolean initialPlaced = false;

        VirtualMouseCard(Context ctx) {
            super(ctx);
            setOrientation(VERTICAL);
            setBackground(LiquidGlass.dockGlass(ctx, LiquidGlass.R_XL));
            setClipToOutline(true);
            setElevation(UuTheme.dpF(ctx, 8));
            bodyContainer = new LinearLayout(ctx);

            // Header bar (Drag handle + Collapse + Close)
            LinearLayout header = new LinearLayout(ctx);
            header.setOrientation(HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            int padH = UuTheme.dp(ctx, 8);
            header.setPadding(padH, UuTheme.dp(ctx, 4), UuTheme.dp(ctx, 4), UuTheme.dp(ctx, 4));

            ImageView icon = UuTheme.iconView(ctx, R.drawable.uu_ic_virtual_mouse, Color.WHITE, 14);
            header.addView(icon);

            TextView title = UuTheme.label(ctx, " " + L10n.tr("虚拟鼠标"), 11, UuTheme.TEXT_SECONDARY_DARK, true);
            LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
            header.addView(title, titleLp);

            ImageView collapseBtn = UuTheme.iconView(ctx, R.drawable.uu_ic_chevron_down, UuTheme.TEXT_SECONDARY_DARK, 18);
            int hitPad = UuTheme.dp(ctx, 8);
            collapseBtn.setPadding(hitPad, hitPad, hitPad, hitPad);
            collapseBtn.setOnClickListener(v -> {
                collapsed = !collapsed;
                releaseAllButtons();
                bodyContainer.setVisibility(collapsed ? GONE : VISIBLE);
                collapseBtn.setRotation(collapsed ? 180f : 0f);
                post(() -> clampToParent(UuViewportCanvasView.this.getWidth(), UuViewportCanvasView.this.getHeight()));
            });
            header.addView(collapseBtn, new LinearLayout.LayoutParams(UuTheme.dp(ctx, 34), UuTheme.dp(ctx, 34)));

            ImageView closeBtn = UuTheme.iconView(ctx, R.drawable.uu_ic_close, UuTheme.TEXT_SECONDARY_DARK, 18);
            closeBtn.setPadding(hitPad, hitPad, hitPad, hitPad);
            closeBtn.setOnClickListener(v -> {
                prefs.setVirtualMouseVisible(false);
                setVirtualMouseVisible(false);
                if (onVirtualMouseClosedByUser != null) onVirtualMouseClosedByUser.run();
            });
            header.addView(closeBtn, new LinearLayout.LayoutParams(UuTheme.dp(ctx, 34), UuTheme.dp(ctx, 34)));

            // Drag header to reposition card
            header.setOnTouchListener(new OnTouchListener() {
                float lastRawX, lastRawY;
                @SuppressLint("ClickableViewAccessibility")
                @Override
                public boolean onTouch(View v, MotionEvent ev) {
                    switch (ev.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN -> {
                            lastRawX = ev.getRawX();
                            lastRawY = ev.getRawY();
                            return true;
                        }
                        case MotionEvent.ACTION_MOVE -> {
                            float dx = ev.getRawX() - lastRawX;
                            float dy = ev.getRawY() - lastRawY;
                            lastRawX = ev.getRawX();
                            lastRawY = ev.getRawY();
                            if (prefs.virtualMouseStyle() == 1) {
                                engine.onVirtualMouseMove(dx, dy);
                            } else {
                                setTranslationX(getTranslationX() + dx);
                                setTranslationY(getTranslationY() + dy);
                                clampToParent(UuViewportCanvasView.this.getWidth(), UuViewportCanvasView.this.getHeight());
                            }
                            return true;
                        }
                    }
                    return false;
                }
            });
            addView(header, new LinearLayout.LayoutParams(UuTheme.dp(ctx, 176), LayoutParams.WRAP_CONTENT));

            // Body container: Touchpad + Scroll Strip + L/M/R Buttons
            bodyContainer.setOrientation(VERTICAL);
            int bodyPad = UuTheme.dp(ctx, 6);
            bodyContainer.setPadding(bodyPad, 0, bodyPad, bodyPad);

            LinearLayout padRow = new LinearLayout(ctx);
            padRow.setOrientation(HORIZONTAL);

            // Mini-touchpad surface (single-layer dark inset)
            View touchPad = new View(ctx);
            touchPad.setBackground(LiquidGlass.drawerInsetCardDrawable(ctx, LiquidGlass.R_SM));
            touchPad.setOnTouchListener(new OnTouchListener() {
                float downX, downY, prevX, prevY;
                long downAt;
                boolean moved;
                @SuppressLint("ClickableViewAccessibility")
                @Override
                public boolean onTouch(View v, MotionEvent ev) {
                    switch (ev.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN -> {
                            downX = prevX = ev.getX();
                            downY = prevY = ev.getY();
                            downAt = ev.getEventTime();
                            moved = false;
                            return true;
                        }
                        case MotionEvent.ACTION_MOVE -> {
                            float dx = ev.getX() - prevX;
                            float dy = ev.getY() - prevY;
                            prevX = ev.getX();
                            prevY = ev.getY();
                            if (!moved && Math.hypot(ev.getX() - downX, ev.getY() - downY) > UuTheme.dpF(ctx, 4)) {
                                moved = true;
                            }
                            if (dx != 0f || dy != 0f) {
                                engine.onVirtualMouseMove(dx * 1.35f, dy * 1.35f);
                            }
                            return true;
                        }
                        case MotionEvent.ACTION_UP -> {
                            if (!moved && (ev.getEventTime() - downAt) < 230 && !btnHeld[0]) {
                                engine.onVirtualMouseButton(1, true);
                                engine.onVirtualMouseButton(1, false);
                            }
                            return true;
                        }
                    }
                    return false;
                }
            });
            LinearLayout.LayoutParams padLp = new LinearLayout.LayoutParams(0, UuTheme.dp(ctx, 74), 1f);
            padLp.setMarginEnd(UuTheme.dp(ctx, 5));
            padRow.addView(touchPad, padLp);

            // Vertical wheel scroll strip
            View wheelStrip = new View(ctx) {
                private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                {
                    tickPaint.setColor(0x55FFFFFF);
                    tickPaint.setStrokeWidth(UuTheme.dpF(ctx, 1.5f));
                    tickPaint.setStrokeCap(Paint.Cap.ROUND);
                }
                @Override
                protected void onDraw(Canvas c) {
                    super.onDraw(c);
                    float cx = getWidth() / 2f;
                    float step = UuTheme.dpF(ctx, 9);
                    float w = UuTheme.dpF(ctx, 5);
                    for (float y = step; y < getHeight() - step / 2f; y += step) {
                        c.drawLine(cx - w, y, cx + w, y, tickPaint);
                    }
                }
            };
            wheelStrip.setBackground(LiquidGlass.drawerInsetCardDrawable(ctx, LiquidGlass.R_SM));
            wheelStrip.setOnTouchListener(new OnTouchListener() {
                float downY;
                float prevY;
                int edgeDir = 0;
                float edgeOverpullDp = 0f;
                long edgeStartMs = 0L;
                final Runnable edgeScrollTick = new Runnable() {
                    @Override
                    public void run() {
                        if (edgeDir == 0 || !wheelStrip.isAttachedToWindow()) return;
                        long elapsedMs = Math.max(0L, android.os.SystemClock.uptimeMillis() - edgeStartMs);
                        float ramp = Math.min(1f, elapsedMs / 650f);
                        float pull = Math.min(1f, edgeOverpullDp / 36f);
                        float speed = Math.min(1f, 0.25f + 0.45f * ramp + 0.35f * pull);
                        float deltaPx = 28f + 16f * speed;
                        engine.onVirtualMouseScroll(edgeDir * deltaPx);
                        wheelStrip.postDelayed(this, Math.round(92f - 46f * speed));
                    }
                };
                private void stopEdgeScroll() {
                    wheelStrip.removeCallbacks(edgeScrollTick);
                    edgeDir = 0;
                    edgeOverpullDp = 0f;
                }
                @SuppressLint("ClickableViewAccessibility")
                @Override
                public boolean onTouch(View v, MotionEvent ev) {
                    if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                        downY = ev.getY();
                        prevY = downY;
                        stopEdgeScroll();
                        v.setBackground(LiquidGlass.accentGlassButtonDrawable(ctx, LiquidGlass.ACCENT_BLUE, LiquidGlass.R_SM));
                        return true;
                    } else if (ev.getActionMasked() == MotionEvent.ACTION_MOVE) {
                        float y = ev.getY();
                        float dy = y - prevY;
                        float ty = y - downY;
                        prevY = y;
                        float edgeInsetPx = UuTheme.dpF(ctx, 12f);
                        float minDragPx = UuTheme.dpF(ctx, 8f);
                        float density = Math.max(1f, ctx.getResources().getDisplayMetrics().density);
                        int nextDir = 0;
                        float overpull = 0f;
                        if (ty <= -minDragPx && y <= edgeInsetPx) {
                            nextDir = -1;
                            overpull = Math.max(0f, edgeInsetPx - y) / density;
                        } else if (ty >= minDragPx && y >= v.getHeight() - edgeInsetPx) {
                            nextDir = 1;
                            overpull = Math.max(0f, y - (v.getHeight() - edgeInsetPx)) / density;
                        }
                        if (nextDir == 0) {
                            stopEdgeScroll();
                        } else {
                            edgeOverpullDp = overpull;
                            if (edgeDir != nextDir) {
                                wheelStrip.removeCallbacks(edgeScrollTick);
                                edgeDir = nextDir;
                                edgeStartMs = android.os.SystemClock.uptimeMillis();
                                wheelStrip.postDelayed(edgeScrollTick, 85L);
                            }
                        }
                        if (dy != 0f) engine.onVirtualMouseScroll(dy);
                        return true;
                    } else if (ev.getActionMasked() == MotionEvent.ACTION_UP || ev.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                        stopEdgeScroll();
                        v.setBackground(LiquidGlass.drawerInsetCardDrawable(ctx, LiquidGlass.R_SM));
                        return true;
                    }
                    return false;
                }
            });
            padRow.addView(wheelStrip, new LinearLayout.LayoutParams(UuTheme.dp(ctx, 30), UuTheme.dp(ctx, 74)));
            bodyContainer.addView(padRow, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

            // L / M / R holdable mouse buttons
            LinearLayout btnRow = new LinearLayout(ctx);
            btnRow.setOrientation(HORIZONTAL);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, UuTheme.dp(ctx, 34));
            rowLp.topMargin = UuTheme.dp(ctx, 5);

            String[] labels = {L10n.tr("左键"), L10n.tr("中键"), L10n.tr("右键")};
            int[] ledgerCodes = {1, 3, 2}; // 1=Left, 3=Middle, 2=Right
            for (int i = 0; i < 3; i++) {
                final int slot = i;
                final int btnCode = ledgerCodes[i];
                TextView btn = UuTheme.label(ctx, labels[i], 12, Color.WHITE, true);
                btn.setGravity(Gravity.CENTER);
                btn.setBackground(LiquidGlass.darkSecondaryGlassButtonDrawable(ctx, LiquidGlass.R_XS));
                btn.setOnTouchListener((v, ev) -> {
                    int act = ev.getActionMasked();
                    if (act == MotionEvent.ACTION_DOWN) {
                        if (!btnHeld[slot]) {
                            btnHeld[slot] = true;
                            btn.setBackground(LiquidGlass.accentGlassButtonDrawable(ctx, 0xFF5C94FA, LiquidGlass.R_XS));
                            engine.onVirtualMouseButton(btnCode, true);
                        }
                        return true;
                    } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                        if (btnHeld[slot]) {
                            btnHeld[slot] = false;
                            btn.setBackground(LiquidGlass.darkSecondaryGlassButtonDrawable(ctx, LiquidGlass.R_XS));
                            engine.onVirtualMouseButton(btnCode, false);
                        }
                        return true;
                    }
                    return false;
                });
                mouseBtns[i] = btn;
                LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
                if (i < 2) bLp.setMarginEnd(UuTheme.dp(ctx, 4));
                btnRow.addView(btn, bLp);
            }
            bodyContainer.addView(btnRow, rowLp);
            addView(bodyContainer, new LinearLayout.LayoutParams(UuTheme.dp(ctx, 176), LayoutParams.WRAP_CONTENT));
        }

        void releaseAllButtons() {
            int[] ledgerCodes = {1, 3, 2};
            for (int i = 0; i < 3; i++) {
                if (btnHeld[i]) {
                    btnHeld[i] = false;
                    if (mouseBtns[i] != null) {
                        mouseBtns[i].setBackground(LiquidGlass.darkSecondaryGlassButtonDrawable(getContext(), LiquidGlass.R_XS));
                    }
                    engine.onVirtualMouseButton(ledgerCodes[i], false);
                }
            }
        }

        void ensureInitialPlacement(int parentW, int parentH) {
            if (parentW <= 0 || parentH <= 0) return;
            if (!initialPlaced) {
                initialPlaced = true;
                int w = getWidth() > 0 ? getWidth() : UuTheme.dp(getContext(), 176);
                int h = getHeight() > 0 ? getHeight() : UuTheme.dp(getContext(), 150);
                setTranslationX(Math.max(UuTheme.dp(getContext(), 12), parentW - w - UuTheme.dp(getContext(), 64)));
                setTranslationY(Math.max(UuTheme.dp(getContext(), 12), parentH - h - UuTheme.dp(getContext(), 56)));
            }
            clampToParent(parentW, parentH);
        }

        void followPointer(float cx, float cy, int parentW, int parentH) {
            if (parentW <= 0 || parentH <= 0) return;
            float offset = UuTheme.dpF(getContext(), 16);
            int w = getWidth() > 0 ? getWidth() : UuTheme.dp(getContext(), 176);
            int h = getHeight() > 0 ? getHeight() : UuTheme.dp(getContext(), 150);
            float tx = cx + offset;
            float ty = cy + offset;
            if (tx + w > parentW) tx = Math.max(0, cx - w - offset);
            if (ty + h > parentH) ty = Math.max(0, cy - h - offset);
            setTranslationX(Math.max(0, Math.min(parentW - w, tx)));
            setTranslationY(Math.max(0, Math.min(parentH - h, ty)));
        }

        void clampToParent(int parentW, int parentH) {
            if (parentW <= 0 || parentH <= 0) return;
            int w = getWidth() > 0 ? getWidth() : UuTheme.dp(getContext(), 176);
            int h = getHeight() > 0 ? getHeight() : UuTheme.dp(getContext(), 36);
            float maxX = Math.max(0, parentW - w);
            float maxY = Math.max(0, parentH - h);
            setTranslationX(Math.max(0, Math.min(maxX, getTranslationX())));
            setTranslationY(Math.max(0, Math.min(maxY, getTranslationY())));
        }
    }
}
