"""Prepare unapproved Admin JSON from a local, rights-cleared IELTS question inventory."""
import argparse
import json
import sys
from collections import Counter
from pathlib import Path
from uuid import UUID

SKILLS = ("listening", "reading", "writing", "speaking", "language", "negative")
PLAN = {"LICENSED": (25, 25, 20, 20, 10, 0), "LIBRARY": (10, 10, 12, 12, 6, 0),
        "AUTHORED": (5, 5, 8, 8, 4, 0), "NEGATIVE": (0, 0, 0, 0, 0, 20)}


def prepare(rows, name, reviewer, author, full):
    if not (name.strip() and reviewer.strip() and author.strip()) or reviewer.strip() == author.strip():
        raise ValueError("Independent reviewer and dataset name required")
    counts, seen, drafts = Counter(), set(), []
    for i, row in enumerate(rows, 1):
        if row.get("cleared") is not True:
            raise ValueError(f"Uncleared source at row {i}")
        origin, group = row["origin"], row["group"]
        if origin not in PLAN or group not in SKILLS or (origin == "NEGATIVE") != (group == "negative"):
            raise ValueError(f"Invalid group at row {i}")
        question = " ".join(row["question"].split())
        chunks = [str(UUID(c)) for c in row["chunks"]]
        if not question or question.casefold() in seen or len(chunks) != len(set(chunks)):
            raise ValueError(f"Duplicate or empty label at row {i}")
        if (origin == "NEGATIVE") != (not chunks) or not row["answer"].strip() or not row["sourceRef"].strip():
            raise ValueError(f"Missing or inconsistent evidence at row {i}")
        seen.add(question.casefold())
        counts[origin, group] += 1
        label = dict(queryText=question, track=row["track"], skillId=row["skillId"],
                     language=row["language"], category=row.get("category", "ANSWERABLE" if chunks else "UNANSWERABLE"),
                     goldChunks=chunks, reviewerId=reviewer.strip(), targetIndex=row.get("targetIndex"))
        drafts.append(dict(label=label, origin=origin, sourceRef=row["sourceRef"],
                           purpose=row["purpose"], mode=row["mode"], referenceAnswer=row["answer"]))
    if not 1 <= len(drafts) <= 200:
        raise ValueError("Expected 1–200 drafts")
    if full:
        gaps = [f"{o}/{g}: {counts[o,g]}/{n}" for o in PLAN for g, n in zip(SKILLS, PLAN[o]) if counts[o,g] != n]
        if gaps:
            raise ValueError("Check distribution: " + ", ".join(gaps))
    return dict(name=name.strip(), cases=drafts)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("inventory", type=Path)
    parser.add_argument("output", type=Path)
    for arg in ("name", "reviewer", "author"):
        parser.add_argument("--"+arg, required=True)
    parser.add_argument("--full", action="store_true")
    args = parser.parse_args()
    try:
        batch = prepare(json.loads(args.inventory.read_text(encoding="utf8")), args.name, args.reviewer, args.author, args.full)
        with args.output.open("x", encoding="utf8") as out:
            json.dump(batch, out, ensure_ascii=False, indent=2)
        print(len(batch["cases"]), "drafts pending independent review")
    except (KeyError, ValueError, TypeError, AttributeError, OSError) as error:
        sys.exit(str(error) if type(error) is ValueError else "Invalid inventory or output unavailable")
