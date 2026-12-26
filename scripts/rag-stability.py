"""Run three independent disposable pilots. This runner only accepts simulation."""
import json
from pathlib import Path
import subprocess
import sys


def main():
    if len(sys.argv) != 1:
        raise SystemExit("No arguments allowed. Simulation only.")
    pilot = Path(__file__).with_name("rag-pilot.py")
    for run in range(1, 4):
        print(f"Starting simulation {run}/3", flush=True)
        process = subprocess.run([sys.executable, str(pilot), "--simulate-20"],
                                 stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, text=True)
        print(process.stdout, end="", flush=True)
        if process.returncode:
            raise SystemExit(f"Simulation {run} failed. Stopped.")
        lines = process.stdout.splitlines()
        receipt = next((line for line in lines if line.startswith("PASS isolated RAG pilot ")), "")
        if not receipt or not any(line.startswith("Calls 25 ") for line in lines):
            raise SystemExit(f"Simulation {run} missing successful receipt.")
        result = json.loads(receipt[receipt.index("{"):])
        hybrid = result["hybrid"]
        if (result["passed"] != 20 or hybrid["embeddingProvider"] != "SIMULATED"
                or hybrid["FaithfulnessSamples"] != 16 or hybrid["CitationAccuracySamples"] != 16
                or hybrid["abstentionRecall"] != 1 or hybrid["pending"] != 4):
            raise SystemExit(f"Simulation {run} had unexpected counts.")
    print("PASS 3/3 synthetic pilots, 60 cases and 75 simulated embedding calls")


if __name__ == "__main__":
    main()
