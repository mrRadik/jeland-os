package app.organicmaps.sdk;

import android.content.Context;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import androidx.annotation.NonNull;
import app.organicmaps.sdk.display.DisplayType;
import app.organicmaps.sdk.location.LocationHelper;
import java.util.function.Consumer;

/**
 * Texture host for embedding the upstream renderer in Compose. SurfaceView's
 * separate window layer does not follow clipped/animated dashboard cards.
 * Touch forwarding follows CoMaps MapView (Apache-2.0; upstream NOTICE retained).
 */
public final class JelandMapView extends TextureView implements TextureView.SurfaceTextureListener {
  private final Map map = new Map(DisplayType.Device);
  private Surface surface;
  private boolean rendererReleased;
  private final Consumer<Boolean> frameListener;
  private boolean presentedFrame;
  private Rect viewport;
  private Rect appliedViewport;
  private int followOffset;
  private int appliedOffset = -1;
  private int bottomWidgetsOffset;
  private int appliedBottomWidgetsOffset = -1;
  public JelandMapView(Context context, LocationHelper location, MapRenderingListener listener,
                       Consumer<Boolean> frameListener) {
    super(context);
    this.frameListener = frameListener;
    map.setLocationHelper(location);
    map.setMapRenderingListener(listener);
    map.onCreate(false);
    setSurfaceTextureListener(this);
    // Compose clips the external texture; keep premultiplied-alpha composition.
    setOpaque(false);
  }
  public Map map() { return map; }
  public boolean hasPresentedFrame() { return presentedFrame; }
  private void updatePresentedFrame(boolean presented) {
    if (presentedFrame == presented) return;
    presentedFrame = presented;
    frameListener.accept(presented);
  }
  public int minimumFollowOffset() {
    // CoMaps adds the marker's maximum extent to its routing offset.
    float visualScale = Math.max(1.35f, getResources().getDisplayMetrics().densityDpi / 160f);
    return Math.round(31.68f * visualScale);
  }
  public void setViewport(int top, int right, int bottom, int offset, boolean routing, int widgetsOffset) {
    viewport = new Rect(0, top, right, bottom);
    followOffset = routing ? Math.max(0, offset - minimumFollowOffset()) : -1;
    bottomWidgetsOffset = widgetsOffset;
    applyViewport();
  }
  private void applyViewport() {
    if (surface == null || viewport == null || !Map.isEngineCreated()) return;
    if (viewport.equals(appliedViewport) && followOffset == appliedOffset && bottomWidgetsOffset == appliedBottomWidgetsOffset) return;
    map.updateMyPositionRoutingOffset(followOffset);
    Framework.nativeSetVisibleRect(viewport.left, viewport.top, viewport.right, viewport.bottom);
    map.updateBottomWidgetsOffset(getContext(), 0, Math.min(getHeight(), bottomWidgetsOffset));
    appliedViewport = new Rect(viewport);
    appliedOffset = followOffset;
    appliedBottomWidgetsOffset = bottomWidgetsOffset;
  }
  @Override public void onSurfaceTextureAvailable(@NonNull SurfaceTexture texture, int width, int height) {
    if (rendererReleased) return;
    surface = new Surface(texture);
    appliedViewport = null;
    Rect frame = new Rect(0, 0, width, height);
    map.onSurfaceCreated(getContext(), surface, frame, getResources().getDisplayMetrics().densityDpi);
    // TextureView does not emit an initial size-changed callback. CoMaps needs
    // this second step when reattaching its existing engine to a new viewport.
    map.onSurfaceChanged(getContext(), surface, frame, true);
    applyViewport();
  }
  @Override public void onSurfaceTextureSizeChanged(@NonNull SurfaceTexture texture, int width, int height) {
    if (rendererReleased) return;
    map.onSurfaceChanged(getContext(), surface, new Rect(0, 0, width, height), false);
    appliedViewport = null;
    applyViewport();
  }
  @Override public boolean onSurfaceTextureDestroyed(@NonNull SurfaceTexture texture) {
    updatePresentedFrame(false);
    if (!rendererReleased) map.onSurfaceDestroyed(false);
    if (surface != null) { surface.release(); surface = null; }
    return true;
  }
  // Called before another display/page receives the single native engine.
  // A later TextureView destroy callback must not tear down its new owner.
  public void releaseRenderer() {
    if (rendererReleased) return;
    rendererReleased = true;
    updatePresentedFrame(false);
    map.onSurfaceDestroyed(false);
    if (surface != null) { surface.release(); surface = null; }
  }
  @Override public void onSurfaceTextureUpdated(@NonNull SurfaceTexture texture) {
    if (!rendererReleased && surface != null) updatePresentedFrame(true);
  }
  @Override public boolean onTouchEvent(MotionEvent event) {
    int action = event.getActionMasked();
    int pointer = event.getActionIndex();
    switch (action) {
      case MotionEvent.ACTION_UP: action = Map.NATIVE_ACTION_UP; pointer = 0; break;
      case MotionEvent.ACTION_POINTER_UP: action = Map.NATIVE_ACTION_UP; break;
      case MotionEvent.ACTION_DOWN: action = Map.NATIVE_ACTION_DOWN; pointer = 0; break;
      case MotionEvent.ACTION_POINTER_DOWN: action = Map.NATIVE_ACTION_DOWN; break;
      case MotionEvent.ACTION_MOVE: action = Map.NATIVE_ACTION_MOVE; pointer = Map.INVALID_POINTER_MASK; break;
      case MotionEvent.ACTION_CANCEL: action = Map.NATIVE_ACTION_CANCEL; break;
      default: return true;
    }
    Map.onTouch(action, event, pointer);
    return true;
  }
}
