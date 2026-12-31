"""Run the paired Coach regression with 100 extra numeric evidence checks, offline only."""
from pathlib import Path
import runpy
import sys

if __name__ == "__main__":
    regression = runpy.run_path(str(Path(__file__).with_name("coach-v5.py")))
    sys.exit(0 if regression["main"](extended=True) else 1)
