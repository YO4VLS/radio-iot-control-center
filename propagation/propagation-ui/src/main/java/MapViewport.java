package ro.radioiot.propagation.ui;

// Normalized screen position = map position * zoom - offset.
final class MapViewport {
    private float zoom = 1, left, top, maxZoom = 8;

    void maxZoom(float limit) { maxZoom = Math.max(1, Math.min(256, limit)); if (zoom > maxZoom) scale(0, .5f, .5f); }

    float zoom() { return zoom; }
    float left() { return left; }
    float top() { return top; }
    float mapX(float x) { return (x + left) / zoom; }
    float mapY(float y) { return (y + top) / zoom; }

    private float clamp(float value) {
        return Math.max(0, Math.min(zoom - 1, value));
    }

    void pan(float dx, float dy) {
        left = clamp(left - dx);
        top = clamp(top - dy);
    }

    void pinch(float previousSpan, float span, float fromX, float fromY, float toX, float toY) {
        if (previousSpan < 1 || span < 1) return;
        transform(span / previousSpan, fromX, fromY, toX, toY);
    }

    void scale(float factor, float x, float y) {
        transform(factor, x, y, x, y);
    }

    private void transform(float factor, float x, float y, float toX, float toY) {
        float anchorX = mapX(x), anchorY = mapY(y);
        zoom = Math.max(1, Math.min(maxZoom, zoom * factor));
        left = clamp(anchorX * zoom - toX);
        top = clamp(anchorY * zoom - toY);
    }
}
