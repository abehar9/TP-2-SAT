import csv
import os
import re
import subprocess
import time
from pathlib import Path
import matplotlib.pyplot as plt

ROOT = Path(os.environ.get("PLANNER_ROOT", ".")).resolve()
BENCHMARKS_ROOT = ROOT / "benchmarks"
CLASSES_DIR = ROOT / "classes"
LIB_DIR = ROOT / "lib"
OUT_DIR = ROOT / "results"
TIMEOUT_SEC = 60

# Matches the folder names in your screenshot
DOMAINS = ["blocksworld", "depots", "gripper", "logistics"]

SAT_MAIN = "fr.uga.pddl4j.examples.sat.SAT"
# PDDL4J's HSP CLI class (verify exact package if your JAR uses a newer PDDL4J layout)
HSP_CANDIDATES = [
    "fr.uga.pddl4j.planners.statespace.HSP",
    "fr.uga.pddl4j.planners.statespace.hsp.HSP",
]

PLAN_LINE_RE = re.compile(r"^\s*(?:\d+\s*:\s*)?\([^)]+\)")
TIME_RE = re.compile(r"total time[:\s]+([0-9.]+)\s*(?:s|sec|seconds)", re.I)


def build_classpath() -> str:
    jars = sorted(str(p) for p in LIB_DIR.glob("*.jar")) if LIB_DIR.exists() else []
    parts = [str(CLASSES_DIR), *jars]
    sep = ";" if os.name == "nt" else ":"
    return sep.join(parts)


def find_domain_dir(domain: str) -> Path:
    dom_dir = BENCHMARKS_ROOT / domain
    if not dom_dir.exists():
        raise FileNotFoundError(f"Missing domain directory: {dom_dir}")
    return dom_dir


def find_problem_files(dom_dir: Path, domain_file: Path) -> list[Path]:
    # Handles flat p01.pddl or nested problem subfolders
    files = [
        p for p in dom_dir.rglob("*.pddl")
        if p.resolve() != domain_file.resolve() and "domain" not in p.stem.lower()
    ]
    return sorted(files)


def parse_makespan(stdout: str) -> int | None:
    lines = [
        ln for ln in stdout.splitlines()
        if PLAN_LINE_RE.match(ln) and "parsing" not in ln.lower()
    ]
    return len(lines) if lines else None


def run_cmd(cmd: list[str], timeout_sec: int) -> tuple[int, str, float, bool]:
    t0 = time.perf_counter()
    try:
        proc = subprocess.run(
            cmd,
            cwd=ROOT,
            capture_output=True,
            text=True,
            timeout=timeout_sec,
        )
        elapsed = time.perf_counter() - t0
        combined = (proc.stdout or "") + "\n" + (proc.stderr or "")
        return proc.returncode, combined, elapsed, False
    except subprocess.TimeoutExpired as exc:
        out = (exc.stdout or "") if isinstance(exc.stdout, str) else ""
        return -1, out, float(timeout_sec), True


def detect_hsp_class(cp: str) -> str:
    for cls in HSP_CANDIDATES:
        rc, out, _, _ = run_cmd(["java", "-cp", cp, cls, "-h"], timeout_sec=10)
        if rc == 0 or "usage" in out.lower() or "hsp" in out.lower():
            return cls
    return HSP_CANDIDATES[0]


def main() -> None:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    cp = build_classpath()
    hsp_main = detect_hsp_class(cp)
    rows = []

    for domain in DOMAINS:
        dom_dir = find_domain_dir(domain)
        domain_file = dom_dir / "domain.pddl"
        if not domain_file.exists():
            domains = list(dom_dir.rglob("*domain*.pddl"))
            if not domains:
                raise FileNotFoundError(f"No domain file found under {dom_dir}")
            domain_file = domains[0]

        problems = find_problem_files(dom_dir, domain_file)
        for prob in problems:
            specs = [
                ("HSP", ["java", "-cp", cp, hsp_main, "-t", str(TIMEOUT_SEC), str(domain_file), str(prob)]),
                ("SAT", ["java", "-cp", cp, SAT_MAIN, "--no-validation", str(domain_file), str(prob)]),
            ]
            for planner, cmd in specs:
                rc, out, elapsed, timed_out = run_cmd(cmd, TIMEOUT_SEC)
                if timed_out:
                    status, makespan = "TIMEOUT", None
                elif rc != 0:
                    status, makespan = "ERROR", None
                else:
                    m = TIME_RE.search(out)
                    if m:
                        elapsed = float(m.group(1))
                    makespan = parse_makespan(out)
                    status = "OK" if makespan is not None else "NO_PLAN"

                rows.append({
                    "domain": domain,
                    "problem": prob.stem,
                    "planner": planner,
                    "status": status,
                    "runtime": elapsed,
                    "makespan": makespan if makespan is not None else "",
                })
                print(f"[{domain}/{prob.stem}] {planner}: {status} t={elapsed:.2f}s len={makespan}")

    csv_path = OUT_DIR / "results.csv"
    with csv_path.open("w", newline="") as f:
        writer = csv.DictWriter(
            f, fieldnames=["domain", "problem", "planner", "status", "runtime", "makespan"]
        )
        writer.writeheader()
        writer.writerows(rows)

    plot_all(rows)


def plot_all(rows: list[dict]) -> None:
    for domain in DOMAINS:
        dom_rows = [r for r in rows if r["domain"] == domain]
        by_prob: dict[str, dict[str, dict]] = {}
        for r in dom_rows:
            by_prob.setdefault(r["problem"], {})[r["planner"]] = r

        probs = sorted(
            by_prob.keys(),
            key=lambda p: (
                by_prob[p].get("HSP", {}).get("status") != "OK",
                float(by_prob[p].get("HSP", {}).get("runtime", TIMEOUT_SEC)),
                int(by_prob[p]["HSP"]["makespan"]) if by_prob[p].get("HSP", {}).get("makespan") != "" else 10**9,
                p,
            ),
        )

        x = list(range(len(probs)))
        hsp_rt = [float(by_prob[p]["HSP"]["runtime"]) for p in probs]
        sat_rt = [float(by_prob[p]["SAT"]["runtime"]) for p in probs]

        fig, ax = plt.subplots(figsize=(9, 4.5))
        ax.plot(x, hsp_rt, marker="o", label="HSP (A*)")
        ax.plot(x, sat_rt, marker="s", label="SAT")
        ax.set_xticks(x)
        ax.set_xticklabels(probs, rotation=45, ha="right")
        ax.set_xlabel("Problems (ordered by HSP difficulty)")
        ax.set_ylabel("Total runtime (s)")
        ax.set_title(f"{domain} — Total Runtime")
        ax.legend()
        ax.grid(True, alpha=0.3)
        fig.tight_layout()
        fig.savefig(OUT_DIR / f"{domain}_runtime.png", dpi=200)
        plt.close(fig)

        hsp_len = [
            float(by_prob[p]["HSP"]["makespan"]) if by_prob[p].get("HSP", {}).get("makespan") != "" else float("nan")
            for p in probs
        ]
        sat_len = [
            float(by_prob[p]["SAT"]["makespan"]) if by_prob[p].get("SAT", {}).get("makespan") != "" else float("nan")
            for p in probs
        ]

        fig, ax = plt.subplots(figsize=(9, 4.5))
        ax.plot(x, hsp_len, marker="o", label="HSP (A*)")
        ax.plot(x, sat_len, marker="s", label="SAT")
        ax.set_xticks(x)
        ax.set_xticklabels(probs, rotation=45, ha="right")
        ax.set_xlabel("Problems (ordered by HSP difficulty)")
        ax.set_ylabel("Makespan (plan length)")
        ax.set_title(f"{domain} — Makespan")
        ax.legend()
        ax.grid(True, alpha=0.3)
        fig.tight_layout()
        fig.savefig(OUT_DIR / f"{domain}_makespan.png", dpi=200)
        plt.close(fig)


if __name__ == "__main__":
    main()