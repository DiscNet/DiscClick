"""Exercise the detector with real OpenCV correlations on synthetic RGB arrays."""
from math import ceil, floor
import sys
import unittest
from pathlib import Path

import cv2
import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "app/src/main/python"))
from detector import Detector


def nearest(x):
    return floor(x + .5)  # Kotlin roundToInt


class Probe:
    """OpenCV reference implementation of TemplateSearch, without an Android device."""
    def __init__(self, pixels, reference):
        self.full = pixels
        self.reference = reference
        self.height, self.width = pixels.shape[:2]
        side = max(self.height, self.width)
        factor = min(1., 960 / side, max(640 / side, 9 / min(reference.shape[:2])))
        size = round(self.width * factor), round(self.height * factor)
        self.gray = cv2.cvtColor(pixels, cv2.COLOR_RGB2GRAY)
        self.small = cv2.resize(self.gray, size, interpolation=cv2.INTER_AREA)
        self.rx = self.width / size[0]
        self.ry = self.height / size[1]

    def match(self, scale):
        w, h = [nearest(n * scale) for n in self.reference.shape[1::-1]]
        if w > self.width or h > self.height or np.ptp(self.small) < 4:
            return None
        rgb = cv2.resize(self.reference, (w, h))
        gray = cv2.cvtColor(rgb, cv2.COLOR_RGB2GRAY)
        sw, sh = nearest(w / self.rx), nearest(h / self.ry)
        coarse = cv2.resize(gray, (sw, sh), interpolation=cv2.INTER_AREA)
        if np.ptp(coarse) < 3:
            return None
        response = cv2.matchTemplate(self.small, coarse, cv2.TM_CCOEFF_NORMED)
        margin = ceil(max(self.rx, self.ry)) + 2
        best, score = None, -1.
        for index in range(3):
            _, strength, _, (px, py) = cv2.minMaxLoc(response)
            if index > 0 and strength < .48:
                break
            x = nearest((px + sw / 2) * self.rx - w / 2)
            y = nearest((py + sh / 2) * self.ry - h / 2)
            l = max(0, min(self.width - w, x - margin))
            t = max(0, min(self.height - h, y - margin))
            window = self.gray[t:max(t+h, y+h+margin), l:max(l+w, x+w+margin)]
            peaks = cv2.matchTemplate(window, gray, cv2.TM_CCOEFF_NORMED)
            _, corr, _, (dx, dy) = cv2.minMaxLoc(peaks)
            left, top = l + dx, t + dy
            region = self.full[top:top + h, left:left + w]
            error = cv2.absdiff(rgb, region).mean() / 255
            current = min(corr, 1. - error)
            if current > score:
                best, score = (corr, error, left, top, w, h), current
            if score >= .965 or strength < .48:
                break
            a, b = max(2, sw // 3), max(2, sh // 3)
            response[max(0, py-b):py+b+1, max(0, px-a):px+a+1] = -1
        return best


class Matching(unittest.TestCase):
    def setUp(self):
        self.patch = np.full((80, 100, 3), 46, np.uint8)
        self.patch[6:70, 12:89] = (40, 130, 230)
        self.patch[16:49, 27:52] = (228, 238, 245)
        self.patch[55:60, 27:73] = 4
        self.tracker = Detector(90, False, 1000)

    def locate(self, screen, patch=None):
        return self.tracker.scan(Probe(screen, self.patch if patch is None else patch), 10, 1)

    def test_center_with_odd_coordinates(self):
        screen = np.full((1600, 720, 3), 46, np.uint8)
        screen[1307:1387, 501:601] = self.patch
        x, y = self.locate(screen)
        self.assertLessEqual(abs(x - 551), 2)
        self.assertLessEqual(abs(y - 1347), 2)

    def test_landscape_scaled_at_edge(self):
        screen = np.full((720, 1600, 3), 46, np.uint8)
        screen[-88:, -110:] = cv2.resize(self.patch, (110, 88))
        x, y = self.locate(screen)
        self.assertLessEqual(abs(x - 1545), 2)
        self.assertLessEqual(abs(y - 676), 2)

    def test_thin_letters_landscape(self):
        # v1.0 returned only 79% for the second position in an otherwise identical frame.
        label = np.full((29, 43, 3), 34, np.uint8)
        cv2.putText(label, "OK", (2, 23), cv2.FONT_HERSHEY_SIMPLEX, .85,
                    (255, 255, 255), 1, cv2.LINE_AA)
        for x, y, factor in [(413, 273, 1.), (416, 271, 1.), (645, 331, .8), (103, 114, 1.2)]:
            with self.subTest(x=x, y=y, factor=factor):
                frame = np.full((720, 1600, 3), 34, np.uint8)
                w, h = nearest(43 * factor), nearest(29 * factor)
                frame[y:y+h, x:x+w] = cv2.resize(label, (w, h))
                cx, cy = self.locate(frame, label)
                self.assertLessEqual(abs(cx - (x + w / 2)), 1)
                self.assertLessEqual(abs(cy - (y + h / 2)), 1)
                self.assertGreater(self.tracker.score, .99)

    def test_second_peak_with_matching_color(self):
        frame = np.full((360, 480, 3), 46, np.uint8)
        wrong = self.patch.copy()
        wrong[6:70, 12:89] = (240, 70, 14)
        wrong[16:49, 27:52] = (228, 238, 245)
        wrong[55:60, 27:73] = 4
        frame[10:90, 20:120] = wrong
        self.assertIsNone(self.locate(frame))
        frame[230:310, 310:410] = self.patch
        self.assertEqual((360, 270), self.locate(frame))

    def test_blank_absent_and_oversized(self):
        screen = np.full((350, 240, 3), 52, np.uint8)
        self.assertIsNone(self.locate(screen))
        self.assertIsNone(self.locate(screen, self.patch * 0))
        self.assertIsNone(self.locate(screen[:40, :60]))


if __name__ == "__main__":
    unittest.main()
