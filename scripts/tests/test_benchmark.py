# Copyright 2026 Google LLC
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

"""Tests for scripts/benchmark.py.

Run with: python3 -m unittest discover -s scripts/tests
"""

import importlib.util
import pathlib
import unittest

SCRIPT = pathlib.Path(__file__).resolve().parents[1] / "benchmark.py"


def load_benchmark():
    spec = importlib.util.spec_from_file_location("benchmark", SCRIPT)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


benchmark = load_benchmark()


def scene(frames):
    return {"frames": frames, "p50": 14.0, "drawP50": 6.0}


class CheckRendersTest(unittest.TestCase):
    def test_every_scene_with_frames_passes(self):
        benchmark.check_renders({"full": scene(299), "scroll": scene(299), "flood": scene(262)})

    def test_a_scene_without_frames_fails(self):
        # Behind the lock screen every scene reports 0 frames and times of 0 ms, which are below
        # every target.
        with self.assertRaises(SystemExit) as raised:
            benchmark.check_renders({"full": scene(0), "scroll": scene(0), "flood": scene(0)})
        self.assertIn("full, scroll, flood", str(raised.exception.code))

    def test_a_missing_scene_fails(self):
        with self.assertRaises(SystemExit) as raised:
            benchmark.check_renders({"full": scene(299), "scroll": scene(299)})
        self.assertIn("flood", str(raised.exception.code))


class ThroughputTest(unittest.TestCase):
    LOG = "\n".join([
        "--------- beginning of main",
        '{"workload":"ascii","mbps":62.1,"seconds":3.0}',
        '{"workload":"cjk","mbps":54.6,"seconds":3.0}',
    ])

    def test_a_finished_run_gives_the_rate_of_each_workload(self):
        rates = benchmark.parse_throughput(self.LOG + '\n{"done":true}')
        self.assertEqual({"ascii": 62.1, "cjk": 54.6}, rates)

    def test_a_run_that_has_not_finished_gives_nothing(self):
        self.assertIsNone(benchmark.parse_throughput(self.LOG))

    def test_a_run_without_the_workloads_fails(self):
        # Without the workloads on the device, ThroughputBenchmark logs only that it is done.
        rates = benchmark.parse_throughput("No workloads in /storage\n{\"done\":true}")
        with self.assertRaises(SystemExit) as raised:
            benchmark.check_throughput("jit", rates)
        self.assertIn("ascii, sgr, cjk, recordings", str(raised.exception.code))

    def test_a_run_with_every_workload_passes(self):
        benchmark.check_throughput("jit", {"ascii": 1.0, "sgr": 1.0, "cjk": 1.0, "recordings": 1.0})


class JvmThroughputResultTest(unittest.TestCase):
    def test_the_ratio_to_xterm_js_is_marked_against_the_target(self):
        self.assertEqual("Met", benchmark.jvm_throughput_result(2.0))
        self.assertEqual("Not met", benchmark.jvm_throughput_result(1.9))

    def test_a_run_without_xterm_js_is_not_measured(self):
        self.assertEqual("Not measured", benchmark.jvm_throughput_result(None))


class DeviceThroughputResultTest(unittest.TestCase):
    def test_the_reference_device_is_marked_against_the_target(self):
        self.assertEqual(("≥ 280 MB/s on a Pixel 9", "Met"), benchmark.device_throughput_result("Pixel 9", "ascii", 314.9))
        self.assertEqual("Not met", benchmark.device_throughput_result("Pixel 9", "ascii", 279.9)[1])

    def test_other_devices_and_the_emulator_are_for_reference(self):
        self.assertEqual("For reference", benchmark.device_throughput_result("Pixel 9 Pro", "ascii", 10.0)[1])
        self.assertEqual("For reference", benchmark.device_throughput_result(None, "ascii", 10.0)[1])


if __name__ == "__main__":
    unittest.main()
