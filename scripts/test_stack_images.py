import runpy
import subprocess
import sys
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

HERE = Path(__file__).parent
sys.path.insert(0, str(HERE))
from stack_images import configure_images, remove_run_images


class TestStackImages(unittest.TestCase):
    def setUp(self):
        self.project = "bandup-check-0123abcd"
        self.env = {"PATH": "/usr/bin", "OPENAI_API_KEY": "unused-fixture"}
        configure_images(self.env, self.project)

    @patch("stack_images.subprocess.run")
    def test_never_touches_owner_or_mismatched_projects(self, run):
        for project in ("bandup-local-0123abcd", "bandup-check-*", "other", ""):
            with self.assertRaises(ValueError):
                configure_images({}, project)
            self.assertFalse(remove_run_images(self.env, project))
        self.assertFalse(remove_run_images(self.env, "bandup-check-88888888"))
        self.assertFalse(remove_run_images(dict(self.env, REGISTRY_PREFIX="bandup"), self.project))
        run.assert_not_called()

    @patch("stack_images.subprocess.run")
    def test_exact_run_tags_only_including_partial_build(self, run):
        gateway = "bandup-check/gateway:" + self.project
        used = "bandup-check/frontend:" + self.project
        refs = [gateway, used, "bandup-check/gateway:bandup-check-88888888",
                "bandup-check/other:" + self.project, "bandup/gateway:local",
                "other/gateway:" + self.project, "postgres:17", gateway]
        run.side_effect = [Mock(stdout="\n".join(refs)), Mock(stdout=used), Mock(stdout="")]
        self.assertTrue(remove_run_images(self.env, self.project))
        self.assertEqual(run.call_count, 3)
        self.assertEqual(run.call_args.args[0], ["docker", "image", "rm", "--no-prune", gateway])
        for call in run.call_args_list:
            self.assertEqual(call.kwargs["env"], {"PATH": "/usr/bin"})

    @patch("stack_images.subprocess.run")
    def test_failure_is_reported_without_force_or_retry(self, run):
        run.side_effect = [Mock(stdout="bandup-check/postgres-vector:" + self.project),
                           Mock(stdout=""), subprocess.TimeoutExpired("docker", 60)]
        self.assertFalse(remove_run_images(self.env, self.project))
        self.assertEqual(run.call_count, 3)

    def test_renamed_projects_have_their_own_tags_without_provider_access(self):
        smoke = runpy.run_path(str(HERE / "local-paid-check.py"))
        for paid in (False, True):
            local = smoke["isolated_stack"](paid=paid)
            self.assertEqual(local.ENV["IMAGE_TAG"], local.PROJECT)
            self.assertEqual(local.ENV["REGISTRY_PREFIX"], "bandup-check")
            self.assertEqual(local.COMPOSE[local.COMPOSE.index("-p") + 1], local.PROJECT)
            self.assertNotIn("OPENAI_API_KEY", local.ENV)
