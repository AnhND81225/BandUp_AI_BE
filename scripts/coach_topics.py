"""Publish one isolated synthetic topic at a time in the disposable Coach stack."""
import json
from pathlib import Path


def topic_publisher(command, author, reviewer, publisher, reviewer_id, publish):
    fixtures = Path(__file__).resolve().parents[1] / "services/ai-tutor-service/src/test/resources/coach-v5.json"
    topics = json.loads(fixtures.read_text())
    previous = None
    sources = "/admin/content/knowledge/sources"

    def prepare(number):
        nonlocal previous
        topic = topics[number - 1]
        if previous:
            command(f"{sources}/{previous}/revoke", dict(expectedVersion=1,
                    reason="End the previous synthetic Coach topic"), publisher)
        source = command(sources, dict(uri=f"urn:bandup:test-only:topic-{number}",
            title="Synthetic " + topic["topic"], author="Synthetic test fixture",
            allowedUses=["DISPLAY","EMBED","TEACH","GENERATE"], license="Synthetic fixture only",
            terms="Disposable testing only", permissionRef="Disposable synthetic fixture",
            attribution="Synthetic Coach exercise", reviewerId=reviewer_id), author)
        previous = source["id"]
        command(f"{sources}/{previous}/review", dict(expectedVersion=0, approved=True,
                evidence="Synthetic independent identity only"), reviewer)
        objective = "Check grammar and evidence for " + topic["topic"]
        item = command("/admin/content/items", dict(sourceId=previous, skillId="writing.task2",
            track="Academic", type="WRITING_TASK_2", language="en", title="Synthetic task "+topic["topic"],
            objective=objective, difficulty="test-only", prompt="Review the language in this draft about "+topic["topic"]+".",
            minutes=40, minWords=250, reviewerId=reviewer_id), author)
        path = "/admin/content/items/"+item["id"]+"/versions/"+item["versionId"]
        command(path+"/submit", dict(expectedVersion=0, reason="Synthetic topic only"), author)
        command(path+"/review", dict(expectedVersion=1, approved=True, evidence="Synthetic review only"), reviewer)
        command(path+"/publish", dict(expectedVersion=2, reason="Disposable test only"), publisher)
        versions = {}
        for i, text in enumerate(topic["sources"]):
            version = publish(source, reviewer_id, "writing.task2", topic["topic"]+" "+str(i+1), objective, text)
            versions[version] = text
        return dict(contentId=item["id"], contentVersionId=item["versionId"], versions=versions)
    return prepare
