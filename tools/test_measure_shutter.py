import unittest

from test_analyze_ladder import import_script


class MotionWitnessTest(unittest.TestCase):
    def test_uniform_motion_variance_and_independent_speed(self):
        estimate = import_script("measure-shutter").estimate
        static = [20.] * 100
        for x, value in enumerate((10, 50, 100, 50, 10), 48):
            static[x] += value
        moving = [20. + sum(static[i+offset]-20 for offset in range(-9,10))/19
                  if 9 <= i < 91 else 20. for i in range(100)]
        length, duration, uncertainty = estimate([static]*2, [moving]*4, 1000, 5)
        self.assertAlmostEqual(length, 19., delta=2.)
        self.assertAlmostEqual(duration, .019, delta=.002)
        self.assertGreater(uncertainty, 0)
        with self.assertRaises(ValueError):
            estimate([static]*2, [static]*4, 1000, 5)
