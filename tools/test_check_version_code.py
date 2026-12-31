#!/usr/bin/env python3
# =============================================================================
# Android version code guard - tools/test_check_version_code.py
# Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
# GPL-3.0-or-later - see LICENSE
# =============================================================================
"""The rule of check_version_code.py: a new version needs a strictly higher versionCode.

Includes the real failure that shipped once: version 0.8.1.0 kept the versionCode of
0.8.0.9, so Android refused to update the installed app.
"""
from __future__ import annotations

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))

import check_version_code as cvc  # noqa: E402

PROPS = "versionMajor=0\nversionMinor=8\nversionPatch=1\nversionBuild=0\nversionCode=79"
GRADLE = 'android { defaultConfig { versionCode = 76; versionName = "0.8.1.4" } }'
GRADLE_FROM_800 = 'val b = if (appVersionBuild != null && appVersionMajor * 10000 + appVersionMinor * 100 + appVersionPatch >= 800) ".$appVersionBuild" else ""'
BADGING ="package: name='x.y' versionCode='80' versionName='0.8.1.1' platformBuildVersionName='17'\nsdkVersion:'26'\n"


class ParseTests(unittest.TestCase):
    def test_properties_with_four_components(self) -> None:
        self.assertEqual(cvc.parse_source(PROPS), ("0.8.1.0", 79))

    def test_properties_with_three_components(self) -> None:
        text = "versionMajor=0\nversionMinor=3\nversionPatch=6\nversionCode=12\n"
        self.assertEqual(cvc.parse_source(text), ("0.3.6", 12))

    def test_the_name_follows_the_rule_of_the_gradle_file(self) -> None:
        def props(major: int, minor: int, patch: int, build: int) -> str:
            return f"versionMajor={major}\nversionMinor={minor}\nversionPatch={patch}\nversionBuild={build}\nversionCode=30\n"

        # HYDRA: the fourth component only from 0.8.0 on, as app/build.gradle.kts says
        self.assertEqual(cvc.parse_source(props(0, 3, 7, 0), GRADLE_FROM_800), ("0.3.7", 30))
        self.assertEqual(cvc.parse_source(props(0, 0, 4, 0), GRADLE_FROM_800), ("0.0.4", 30))
        self.assertEqual(cvc.parse_source(props(0, 1, 3, 0), GRADLE_FROM_800), ("0.1.3", 30))
        self.assertEqual(cvc.parse_source(props(0, 8, 1, 1), GRADLE_FROM_800), ("0.8.1.1", 30))
        self.assertEqual(cvc.parse_source(props(0, 8, 0, 0), GRADLE_FROM_800), ("0.8.0.0", 30))
        # another threshold, always, and never
        self.assertEqual(cvc.parse_source(props(0, 3, 7, 2), GRADLE_FROM_800.replace("800", "300")), ("0.3.7.2", 30))
        self.assertEqual(cvc.parse_source(props(0, 3, 7, 2), "versionBuild always"), ("0.3.7.2", 30))
        self.assertEqual(cvc.parse_source(props(0, 8, 1, 1), "no fourth component here"), ("0.8.1", 30))
        # no gradle text: the rule of the family
        self.assertEqual(cvc.parse_source(props(0, 3, 7, 0)), ("0.3.7", 30))

    def test_the_apk_name_may_differ_only_in_the_fourth_component(self) -> None:
        self.assertTrue(cvc.same_name("0.3.7", "0.3.7"))
        self.assertTrue(cvc.same_name("0.3.7.0", "0.3.7"))
        self.assertTrue(cvc.same_name("0.8.1.1", "0.8.1.1"))
        self.assertFalse(cvc.same_name("0.3.7", "0.3.8"))

    def test_gradle_literals(self) -> None:
        self.assertEqual(cvc.parse_source(GRADLE), ("0.8.1.4", 76))

    def test_nothing_to_read(self) -> None:
        self.assertIsNone(cvc.parse_source("plugins { }"))

    def test_badging_line(self) -> None:
        self.assertEqual(cvc.parse_badging(BADGING), ("0.8.1.1", 80))
        self.assertIsNone(cvc.parse_badging("nothing"))


class RuleTests(unittest.TestCase):
    def test_the_failure_that_shipped_is_caught(self) -> None:
        problems = cvc.evaluate(("0.8.0.9", 79), ("0.8.1.0", 79))
        self.assertEqual(len(problems), 1)
        self.assertIn(cvc.RULE_ID, problems[0])

    def test_a_new_version_with_a_higher_code_passes(self) -> None:
        self.assertEqual(cvc.evaluate(("0.8.1.0", 79), ("0.8.1.1", 80)), [])

    def test_a_new_version_with_a_lower_code_fails(self) -> None:
        self.assertTrue(cvc.evaluate(("0.8.1.0", 79), ("0.8.1.1", 70)))

    def test_the_same_version_after_the_release_passes(self) -> None:
        self.assertEqual(cvc.evaluate(("0.8.1.0", 79), ("0.8.1.0", 79)), [])

    def test_a_lower_code_fails_even_with_the_same_name(self) -> None:
        self.assertTrue(cvc.evaluate(("0.8.1.0", 79), ("0.8.1.0", 78)))

    def test_no_release_means_nothing_to_compare(self) -> None:
        self.assertEqual(cvc.evaluate(None, ("0.0.1", 1)), [])


class CommandTests(unittest.TestCase):
    def run_guard(self, text: str, previous: str, name: str = "app/version.properties") -> int:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / name
            path.parent.mkdir(parents=True)
            path.write_text(text, encoding="utf-8")
            return cvc.main(["--root", tmp, "--previous", previous])

    def test_exit_codes(self) -> None:
        self.assertEqual(self.run_guard(PROPS, "0.8.0.9:79"), 1)
        self.assertEqual(self.run_guard(PROPS, "0.8.0.9:78"), 0)
        self.assertEqual(self.run_guard(GRADLE, "0.8.1.3:76", "app/build.gradle.kts"), 1)
        self.assertEqual(self.run_guard(GRADLE, "0.8.1.3:75", "wear/build.gradle.kts"), 0)

    def test_a_folder_without_a_version_is_an_error(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            self.assertEqual(cvc.main(["--root", tmp, "--previous", "1:1"]), 2)


class PublishedReleaseTests(unittest.TestCase):
    def fake(self, file_answer):
        def run(args):
            if args[0] == "release":
                return subprocess.CompletedProcess(args, 0, "v0.0.7\n", "")
            return subprocess.CompletedProcess(args, *file_answer)
        return run

    def ask(self, file_answer):
        with mock.patch.object(cvc, "gh", self.fake(file_answer)):
            return cvc.latest_release_version("owner/name", cvc.SOURCES[0])

    def test_a_refused_read_of_a_published_version_is_an_error(self) -> None:
        with self.assertRaises(RuntimeError):
            self.ask((1, "", "gh: API rate limit exceeded (HTTP 403)"))

    def test_a_release_without_a_readable_version_is_an_error(self) -> None:
        with self.assertRaises(RuntimeError):
            self.ask((1, "", "gh: Not Found (HTTP 404)"))


if __name__ == "__main__":
    unittest.main()
