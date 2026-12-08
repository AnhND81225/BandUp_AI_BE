"""Synthetic temporary envs only; actual owner files are never opened by these tests."""
import importlib.util
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
spec=importlib.util.spec_from_file_location('local_setup',Path(__file__).with_name('init-local.py'))
setup=importlib.util.module_from_spec(spec);spec.loader.exec_module(setup)

class LocalSetupTest(unittest.TestCase):
 def test_fresh_private_config_has_unique_variables_blank_provider_keys_and_generated_internal_secrets(self):
  template=(Path(__file__).resolve().parents[1]/'.env.example').read_text()
  with tempfile.TemporaryDirectory() as folder:
   root=Path(folder);(root/'.env.example').write_text(template);self.assertTrue(setup.create(root));file=root/'.env';self.assertEqual(0o600,file.stat().st_mode&0o777)
   values=dict(line.split('=',1) for line in file.read_text().splitlines() if line and not line.startswith('#'))
   self.assertEqual('',values['OPENAI_API_KEY']);self.assertEqual('',values['DEEPGRAM_API_KEY']);self.assertGreaterEqual(len(values['MEDIA_SIGNING_KEY']),32);self.assertNotEqual(values['AI_DB_PASSWORD'],values['PROFILE_DB_PASSWORD']);self.assertTrue(values['COMPOSE_PROJECT_NAME'].startswith('bandup-local-'))
   # No read or update of a pre-existing env, even when it cannot be parsed.
   with patch.object(Path,'read_text',side_effect=AssertionError('existing file opened')): self.assertFalse(setup.create(root))
 def test_symlinks_are_preserved_without_following_them(self):
  with tempfile.TemporaryDirectory() as folder:
   root=Path(folder);os.symlink(root/'missing-owner-file',root/'.env');self.assertFalse(setup.create(root));self.assertTrue((root/'.env').is_symlink())
 def test_duplicate_template_variable_is_rejected(self):
  with self.assertRaises(ValueError):setup.values('OPENAI_API_KEY=\nOPENAI_API_KEY=\n')
