"""Original exercises for the disposable Reading and Listening browser check."""
import base64
from io import BytesIO
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
import wave


def recording(lines):
    # Generate speech locally. Keep only canonical PCM in the disposable content store.
    audio, cues = BytesIO(), []
    with TemporaryDirectory() as tmp, wave.open(audio, 'wb') as out:
        out.setparams((1, 2, 16000, 0, 'NONE', 'PCM'))
        for i, text in enumerate(lines):
            path = Path(tmp) / f'{i}.wav'
            subprocess.run(['say', '-v', 'Daniel', '-r', '150', '-o', str(path),
                            '--data-format=LEI16@16000', text], check=True)
            with wave.open(str(path), 'rb') as clip:
                assert clip.getparams()[:3] == (1, 2, 16000)
                samples = clip.readframes(clip.getnframes())
                assert any(samples)
            start = out.tell() // 16
            out.writeframes(samples + bytes(16000))
            cues.append(dict(startMs=start, endMs=out.tell() // 16, text=text))
    return dict(wave=base64.b64encode(audio.getvalue()).decode(), transcript=cues,
                evidence={f'q{i+1}': i for i in range(len(lines))})


def publish(command, author, reviewer, publisher, source, reviewer_id):
    fixtures = {}
    for skill, title, rows in [
        ('reading', 'A garden above the station', [
            ('The rooftop garden opens on Saturdays.', 'When is the garden open?', ['Friday', 'Saturday'], 1),
            ('Volunteers grow herbs for the local market.', 'What do they grow?', ['Herbs', 'Apples'], 0),
            ('Visitors enter through the east gate.', 'Where is the entrance?', ['West', 'East'], 1)]),
        ('listening', 'Library orientation', [
            ('Welcome to the library. The study room opens at nine.', 'When does the study room open?', ['Eight', 'Nine'], 1),
            ('Please leave your bags in the lockers downstairs.', 'Where should bags be left?', ['Lockers', 'Reception'], 0),
            ('The workshop will take place on Thursday afternoon.', 'When is the workshop?', ['Monday', 'Thursday'], 1)])]:
        lines = [row[0] for row in rows]
        listening = skill == 'listening'
        section = recording(lines) if listening else dict(
            passage='\n\n'.join(lines),
            evidence={f'q{i+1}': dict(kind='PARAPHRASE', quote=line) for i, line in enumerate(lines)},
            vocabulary=[dict(lemma='garden', sense='a place to grow plants', context=lines[0])])
        questions = [dict(id=f'q{i+1}', skillId=skill, patternKey='detail' if listening else 'paraphrase',
                          prompt=prompt, choices=choices, answer=answer, critical=False, explanation=line)
                     for i, (line, prompt, choices, answer) in enumerate(rows)]
        body = dict(sourceId=source['id'], reviewerId=reviewer_id, type=skill.upper(), skillId=skill,
                    title=title, track='Academic', objective='Identify key details', difficulty='A2',
                    minutes=5, coverageReviewRef='Disposable browser exercise', reviewAfterDays=30,
                    prerequisites=[], questions=questions)
        body[skill] = section
        item = command('/admin/content/bank', body, author)
        path = '/admin/content/items/' + item['id'] + '/versions/' + item['versionId']
        command(path+'/submit', dict(expectedVersion=0, reason='Browser fixture'), author)
        command(path+'/review', dict(expectedVersion=1, approved=True, evidence='Checked disposable key'), reviewer)
        command(path+'/publish', dict(expectedVersion=2, reason='Isolated browser check'), publisher)
        fixtures[skill] = dict(title=title, version=item['versionId'], lines=lines, cues=section.get('transcript'))
    return fixtures


def publish_exams(command, author, reviewer, publisher, source, reviewer_id):
    sections = publish(command, author, reviewer, publisher, source, reviewer_id)
    pair = {key: value['version'] for key, value in sections.items()}
    for key, title, prompt in [
        ('writing', 'Transport choices', 'Should towns invest in bus routes instead of wider roads? Explain your position with examples.'),
        ('discussion', 'Public spaces', 'Describe a public space in your town and explain how it could be improved.'),
    ]:
        item = command('/admin/content/items', dict(
            sourceId=source['id'], skillId='writing.task2', track='Academic', type='WRITING_TASK_2',
            language='en', title=title, prompt=prompt, objective='Support a position with reasons',
            difficulty='B1', minutes=40, minWords=250, reviewerId=reviewer_id), author)
        path = '/admin/content/items/' + item['id'] + '/versions/' + item['versionId']
        command(path+'/submit', dict(expectedVersion=0, reason='Disposable exam'), author)
        command(path+'/review', dict(expectedVersion=1, approved=True, evidence='Independent fixture review'), reviewer)
        command(path+'/publish', dict(expectedVersion=2, reason='Isolated exam acceptance'), publisher)
        pair[key] = item['versionId']
    exams = {}
    for mode, title in [('full', 'City life and public spaces'), ('short', 'Library and garden')]:
        body = dict(pair, title=title, evidence='Reviewed disposable exam sections')
        if mode == 'short':
            del body['writing'], body['discussion']
        reviewed = command('/admin/content/exams/review', body, reviewer)
        result = command('/admin/content/exams/'+reviewed['id']+'/publish', {}, publisher)
        assert result['state'] == 'PUBLISHED'
        exams[mode] = dict(id=reviewed['id'], title=title)
    print('PASS published two reviewed exam formats', flush=True)
    return exams
