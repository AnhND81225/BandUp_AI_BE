"""Exercise lost publication acknowledgments against one disposable simulation."""
import contextlib
import io
import json
from pathlib import Path
import runpy
import sys
from unittest.mock import patch


def main():
    if len(sys.argv) != 1:
        raise SystemExit("No arguments allowed. Simulation only.")
    pilot = runpy.run_path(str(Path(__file__).with_name("rag-pilot.py")))
    smoke = pilot["smoke"]
    stack = smoke.isolated_stack(paid=False)
    send = stack.request
    documents = {}

    def inject(method, url, *args, **kwargs):
        if method == "POST" and url.endswith("/publish"):
            attempts = documents.setdefault(url, [])
            attempts.append(kwargs["extra_headers"]["Idempotency-Key"])
            if len(attempts) == 1:
                if len(documents) == 1:
                    return 503, None
                if len(documents) == 2:
                    response = send(method, url, *args, **kwargs)
                    return (503, None) if response[0] == 200 else response
        return send(method, url, *args, **kwargs)

    output = io.StringIO()
    with patch.object(sys, "argv", ["rag-pilot.py", "--simulate-20"]), \
         patch.object(smoke, "isolated_stack", return_value=stack), \
         patch.object(stack, "request", side_effect=inject), contextlib.redirect_stdout(output):
        pilot["main"]()
    lines = output.getvalue().splitlines()
    receipt = next((line for line in lines if line.startswith("PASS isolated RAG pilot ")), "")
    if not receipt or not any(line.startswith("Calls 25 ") for line in lines):
        raise SystemExit("Missing complete simulation receipt.")
    result = json.loads(receipt[receipt.index("{"):])
    counters = result["recovery"]
    attempts = list(documents.values())
    if (result["passed"] != 20 or result["hybrid"]["embeddingProvider"] != "SIMULATED"
            or [len(keys) for keys in attempts] != [2, 1, 1, 1, 1]
            or len(set(attempts[0])) != 1 or counters["publishChecks"] != 2
            or counters["confirmedPublishes"] != 1 or counters["publishRetries"] != 1):
        raise SystemExit("Unexpected publication recovery counts.")
    print("PASS 20 simulated cases, 25 embedding calls, two injected 503s", json.dumps(counters))


if __name__ == "__main__":
    main()
