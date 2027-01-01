"""Search, scoring and rearming. Coordinates supplied by the native probe are in screen pixels."""

from math import isfinite


class Detector:
    # Search nearby scales before trying bigger changes in screenshot density.
    SCALES = (1.0, .95, 1.05, .90, 1.10, .85, 1.15, .80, 1.20, .75, 1.25)
    EXTENDED_SCALES = (.70, 1.35, .65, 1.45, .60, 1.60, .55, 1.75, .50, 2.0, .45, 2.25, .40, 2.5)

    def __init__(self, threshold_percent, repeat, interval_ms):
        self.threshold = threshold_percent / 100.0
        self.interval = interval_ms if repeat else None
        self.last_tap = None
        self.misses = 0
        self.generation = None
        self.score = 0.0
        self.last_scale = 1.0

    def scan(self, probe, now_ms, generation):
        if self.generation != generation:
            self.generation = generation
            self.last_tap = None
            self.misses = 0
            self.last_scale = 1.0

        best = None
        self.score = 0.0
        # Prioritize the scale from the last hit when following a stable UI element.
        scales = tuple(dict.fromkeys((self.last_scale,) + self.SCALES))
        # The extra search is only needed when regular scales cannot find a target.
        # This keeps frame analysis responsive on slower Android devices.
        for scale in scales + self.EXTENDED_SCALES:
            result = probe.match(scale)
            if result is None or not all(isfinite(v) for v in result):
                continue
            correlation, color_error, x, y, w, h = result
            score = min(correlation, 1.0 - color_error)
            self.score = max(self.score, score)
            if score >= self.threshold and (best is None or score > best[0]):
                best = (score, x + w / 2, y + h / 2)
                self.last_scale = scale
                if score >= 0.965:
                    break
            if scale == scales[-1] and best is not None:
                break

        if best is None:
            self.misses += 1
            if self.score < self.threshold - 0.08 or self.misses >= 2:
                self.last_tap = None
            return None

        self.misses = 0
        if self.last_tap is not None:
            if self.interval is None or now_ms - self.last_tap < self.interval:
                return None
        _, cx, cy = best
        return (round(cx), round(cy))

    def inspect(self, probe, now_ms, generation):
        point = self.scan(probe, now_ms, generation)
        # Never round a rejected 89.9% observation up to a 90% threshold.
        percent = min(100, int(self.score * 100 + 1e-5))
        if point is None:
            return percent, -1, -1, int(self.score >= self.threshold)
        return percent, point[0], point[1], 0

    def confirmed(self, now_ms, generation):
        if generation == self.generation:
            self.last_tap = now_ms
