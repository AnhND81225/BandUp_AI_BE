"""Offline verification of the owner-run Coach receipt using synthetic responses."""
import contextlib
import io
import runpy
import unittest
from pathlib import Path
from unittest.mock import Mock

smoke = runpy.run_path(str(Path(__file__).with_name('local-paid-check.py')))
case = smoke['CASE']


class CoachReceiptTest(unittest.TestCase):
    def verify(self, *, text=None, citation=None, saved=None, proof_change=None):
        evidence = dict(quote=case['source'].split('.')[0], chunkId='chunk', documentVersionId='version')
        evidence.update(citation or {})
        proof = dict(promptVersion='grounded-coach-v6.0', providerMode='OPENAI', groundingStatus='GROUNDED',
                     reply=text or case['answer']+' Many requires a plural noun and a plural subject takes go.',
                     citations=[evidence])
        proof.update(proof_change or {})
        reply = dict(role='ASSISTANT', jobId='j', text=proof['reply'], citations=proof['citations'],
                     providerMode='OPENAI', groundingStatus='GROUNDED')
        reply.update(saved or {})
        post = Mock(side_effect=[{'id': 't'}, {'id': 'j'}])
        get = Mock(side_effect=[{'state': 'COMPLETED', 'result': proof}, {'messages': [reply]}])
        with contextlib.redirect_stdout(io.StringIO()):
            try:
                return smoke['check_coach'](post, get, 'a', 'version')
            finally:
                self.assertEqual(2, post.call_count)
                self.assertEqual(post.call_args.args[1], {'text': case['question']})

    def test_matching_openai_receipt(self):
        self.assertNotIn(case['answer'], case['source'] + case['question'] + case['draft'])
        self.assertEqual(0, self.verify())

    def test_reject_mismatched_history(self):
        for change in [{'providerMode': 'SIMULATED'}, {'jobId': 'other'},
                       {'groundingStatus': 'UNAVAILABLE'}, {'citations': []}, {'text': 'different'}]:
            with self.subTest(change=change), self.assertRaises(RuntimeError):
                self.verify(saved=change)

    def test_consistent_but_wrong_evidence(self):
        for change in [{'documentVersionId': 'other'}, {'chunkId': ''}, {'quote': 'invented source text'},
                       {'quote': 'Many'}]:
            with self.subTest(change=change), self.assertRaises(RuntimeError):
                self.verify(citation=change)
        with self.assertRaises(RuntimeError):
            self.verify(proof_change={'providerMode': 'SIMULATED'})

    def test_wrong_answer_even_when_grounded(self):
        for wrong in case['nearMisses']:
            with self.subTest(wrong=wrong), self.assertRaises(RuntimeError):
                self.verify(text=wrong+' Another option is '+case['answer'])
        with self.assertRaises(RuntimeError):
            self.verify(text=case['answer'])

    def test_failed_job_is_not_replayed(self):
        post = Mock(side_effect=[{'id': 't'}, {'id': 'j'}])
        with self.assertRaises(RuntimeError):
            smoke['check_coach'](post, Mock(return_value={'state': 'FAILED'}), 'a', 'version')
        self.assertEqual(2, post.call_count)
