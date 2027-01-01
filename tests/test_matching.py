"""Exercise the detector with real OpenCV correlations on synthetic RGB arrays."""
import sys
import unittest
from pathlib import Path

import cv2
import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "app/src/main/python"))
from detector import Detector


class Probe:
    def __init__(self, pixels, reference):
        self.reference = reference
        self.height, self.width = pixels.shape[:2]
        factor = min(1., 960 / max(self.height, self.width))
        size = round(self.width * factor), round(self.height * factor)
        self.frame = cv2.resize(pixels, size, interpolation=cv2.INTER_AREA)
        self.gray = cv2.cvtColor(self.frame, cv2.COLOR_RGB2GRAY)

    def ratioX(self):
        return self.width / self.frame.shape[1]

    def ratioY(self):
        return self.height / self.frame.shape[0]

    def match(self, scale):
        w = round(self.reference.shape[1] * scale / self.ratioX())
        h = round(self.reference.shape[0] * scale / self.ratioY())
        if w > self.gray.shape[1] or h > self.gray.shape[0] or min(w, h) < 6:
            return None
        rgb = cv2.resize(self.reference, (w, h), interpolation=cv2.INTER_AREA)
        gray = cv2.cvtColor(rgb, cv2.COLOR_RGB2GRAY)
        if np.ptp(gray) < 8:
            return None
        score = cv2.matchTemplate(self.gray, gray, cv2.TM_CCOEFF_NORMED)
        _, strength, _, (x, y) = cv2.minMaxLoc(score)
        delta = cv2.absdiff(rgb, self.frame[y:y + h, x:x + w])
        return strength, delta.mean() / 255, x, y, w, h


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

    def test_blank_absent_and_oversized(self):
        screen = np.full((350, 240, 3), 52, np.uint8)
        self.assertIsNone(self.locate(screen))
        self.assertIsNone(self.locate(screen, self.patch * 0))
        self.assertIsNone(self.locate(screen[:40, :60]))


if __name__ == "__main__":
    unittest.main()
