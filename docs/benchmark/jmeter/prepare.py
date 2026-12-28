"""Generate deterministic JMeter inputs beside this script."""
import random
from pathlib import Path


def write_codes(name, codes, seed):
    random.Random(seed).shuffle(codes)
    Path(__file__).with_name(name).write_text("\n".join(codes) + "\n", encoding="ascii")


if __name__ == "__main__":
    write_codes("multi.csv", [f"Bench{i:03}" for i in range(1, 101)] * 30, 42)
    for i in range(1, 4):
        write_codes(f"absent{i}.csv", [f"Z{i}{x:06}" for x in range(10000)], 12 + i)
