"""Offline verification of the owner-run Coach receipt using synthetic responses."""
import contextlib
import io
import runpy
import unittest
from pathlib import Path
from unittest.mock import Mock

check_coach = runpy.run_path(str(Path(__file__).with_name('local-paid-check.py')))['check_coach']


class CoachReceiptTest(unittest.TestCase):
    def test_only_matching_openai_reply_passes_without_resending(self):
        proof = dict(promptVersion='grounded-coach-v1', reply='Try again.', citations=[{'quote': 'rule'}])
        reply = dict(role='ASSISTANT', jobId='j', text=proof['reply'], citations=proof['citations'],
                     providerMode='OPENAI', groundingStatus='GROUNDED')
        for change in [{}, {'providerMode': 'SIMULATED'}, {'jobId': 'other'},
                       {'groundingStatus': 'UNAVAILABLE'}, {'citations': []}, {'text': 'different'}]:
            with self.subTest(change=change), contextlib.redirect_stdout(io.StringIO()):
                post = Mock(side_effect=[{'id': 't'}, {'id': 'j'}])
                get = Mock(side_effect=[{'state': 'COMPLETED', 'result': proof},
                                        {'messages': [dict(reply, **change)]}])
                if change:
                    with self.assertRaises(RuntimeError):
                        check_coach(post, get, 'a')
                else:
                    self.assertEqual(0, check_coach(post, get, 'a'))
                self.assertEqual(2, post.call_count)
