import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "app/src/main/python"))
from detector import Detector


class Scene:
    def __init__(self):
        self.objects = {1.0: (0.99, 0.01, 100, 50, 40, 28)}
        self.calls = []

    def match(self, scale):
        self.calls.append(scale)
        return self.objects.get(scale)


class Policy(unittest.TestCase):
    def setUp(self):
        self.scene = Scene()
        self.detector = Detector(90, False, 1000)

    def scan(self, time, generation=1):
        return self.detector.scan(self.scene, time, generation)

    def test_visible_until_disappearance(self):
        self.assertEqual((120, 64), self.scan(0))
        self.assertEqual([1.0], self.scene.calls)
        self.detector.confirmed(0, 1)
        self.assertIsNone(self.scan(10000))
        target = self.scene.objects.pop(1.0)
        self.assertIsNone(self.scan(10100))
        self.scene.objects[1.0] = target
        self.assertEqual((120, 64), self.scan(10200))

    def test_canceled_or_stale(self):
        self.assertIsNotNone(self.scan(0))
        self.assertIsNotNone(self.scan(200))
        self.detector.confirmed(201, 1)
        self.assertIsNotNone(self.scan(220, 2))
        self.detector.confirmed(222, 1)
        self.assertIsNotNone(self.scan(230, 2))

    def test_repeat(self):
        self.detector = Detector(90, True, 1000)
        self.assertIsNotNone(self.scan(100))
        self.detector.confirmed(150, 1)
        self.assertIsNone(self.scan(1149))
        self.assertIsNotNone(self.scan(1150))

    def test_scale_and_color(self):
        self.scene.objects = {1.: (.99, .4, 0, 0, 10, 12), .9: (.94, .02, 23, 5, 12, 14),
                              1.1: (.96, .01, 100, 72, 50, 20)}
        self.assertEqual((125, 82), self.scan(1))

    def test_floating_diagnostics(self):
        inspect = self.detector.inspect
        self.assertEqual((99, 120, 64, 0), inspect(self.scene, 0, 1))
        self.detector.confirmed(10, 1)
        self.assertEqual((99, -1, -1, 1), inspect(self.scene, 100, 1))
        self.scene.objects[1.] = (0.8999, 0.02, 100, 50, 40, 28)
        self.assertEqual((89, -1, -1, 0), inspect(self.scene, 200, 1))
        self.scene.objects.clear()
        self.assertEqual((0, -1, -1, 0), inspect(self.scene, 300, 1))

    def test_scale_priority_reset_on_rotation(self):
        self.scene.objects = {1.20: (0.99, 0.01, 1200, 650, 120, 60)}
        self.assertEqual((1260, 680), self.scan(0))
        self.scene.calls.clear()
        self.assertEqual((1260, 680), self.scan(20))
        self.assertEqual([1.20], self.scene.calls)
        self.scene.calls.clear()
        self.scan(40, 2)
        self.assertEqual(1.0, self.scene.calls[0])

    def test_invalid_or_wrong_color(self):
        self.scene.objects = {1.: (float("nan"), 0, 0, 0, 10, 12), .9: (.98, .31, 0, 0, 9, 11)}
        self.assertIsNone(self.scan(0))

    def test_extended_scale_when_zoomed_out(self):
        self.scene.objects = {.5: (.98, .01, 60, 40, 25, 25)}
        self.assertEqual((72, 52), self.scan(20))
        self.assertIn(.5, self.scene.calls)

    def test_extended_scale_when_zoomed_in(self):
        self.scene.objects = {2.0: (.99, .01, 90, 70, 100, 80)}
        self.assertEqual((140, 110), self.scan(20))
        self.assertIn(2.0, self.scene.calls)

    def test_fast_path_skips_extended_search(self):
        self.assertEqual((120, 64), self.scan(20))
        self.assertEqual([1.0], self.scene.calls)

    def test_near_threshold_does_not_retrigger(self):
        self.scan(0)
        self.detector.confirmed(1, 1)
        target = self.scene.objects[1.]
        self.scene.objects[1.] = (.89, *target[1:])
        self.assertIsNone(self.scan(200))
        self.scene.objects[1.] = target
        self.assertIsNone(self.scan(420))


if __name__ == "__main__":
    unittest.main()
