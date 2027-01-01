"""Template search and per-appearance policy. The probe keeps pixels in native memory."""

from math import isfinite


class Detector:
    def __init__(self, threshold_percent, repeat, interval_ms):
        self.threshold = threshold_percent / 100.0
        self.interval = interval_ms if repeat else None
        self.last_tap = None
        self.misses = 0
        self.generation = None

    def scan(self, probe, now_ms, generation):
        if self.generation != generation:
            self.generation = generation
            self.last_tap = None
            self.misses = 0

        # Normal size first. Avoid two extra correlations on an unambiguous hit.
        best = None
        strongest = 0.0
        for scale in (1.0, 0.90, 1.10):
            result = probe.match(scale)
            if result is None:
                continue
            correlation, color_error, x, y, w, h = result
            if not all(isfinite(v) for v in result):
                continue
            score = min(correlation, 1.0 - color_error)
            strongest = max(strongest, score)
            if score >= self.threshold and (best is None or score > best[0]):
                best = (score, x + w / 2, y + h / 2)
                if score >= 0.965:
                    break

        if best is None:
            # A near miss can be caused by a transition or subpixel movement.
            self.misses += 1
            if strongest < self.threshold - 0.08 or self.misses >= 2:
                self.last_tap = None
            return None

        self.misses = 0
        if self.last_tap is not None:
            if self.interval is None or now_ms - self.last_tap < self.interval:
                return None

        _, cx, cy = best
        return (round(cx * probe.ratioX()), round(cy * probe.ratioY()))

    def confirmed(self, now_ms, generation):
        # A cancelled gesture or a result discarded by the UI must not latch.
        if generation == self.generation:
            self.last_tap = now_ms
