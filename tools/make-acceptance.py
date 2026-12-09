#!/usr/bin/env python3
"""Package handset evidence for Shutterweave's local mode qualification."""
import argparse
import json
from pathlib import Path

MODES = {"NIGHT_HDR", "LONG_EXPOSURE", "LIGHT_TRAILS"}


def load(path):
    with path.open(encoding="utf-8") as stream:
        return json.load(stream)


def run_summary(report):
    fields = ("profileIdentity", "evidenceId", "windowNs", "creativeFrames", "droppedForOutput",
              "peakMeasuredPssKb", "finishRenderNs", "completedWindow")
    measured = {field: report[field] for field in fields}
    export = report["lastExportMeasurement"]
    measured["peakMeasuredPssKb"] = max(measured["peakMeasuredPssKb"], export["observedMaxPssKb"])
    measured["finishRenderNs"] += export["elapsedNs"]
    if report.get("captureStartMismatch") or report.get("captureStartMissing"):
        raise ValueError("Endurance report has unresolved exposure timestamps")
    if report.get("shortStackFallback"):
        raise ValueError("Short HDR fallback used only the short stack. Run the Short-only control or repeat the bracketed capture")
    if report.get("physicalLensSwitchObserved"):
        raise ValueError("Endurance report switched physical lens")
    if report.get("creativeProcessingErrors") or not report.get("sdrPublished"):
        raise ValueError("Each endurance shot needs successful processing and SDR publication")
    if report.get("injectedImagesDiscarded") or report.get("injectedResultsDiscarded") or report.get("debugSlowConsumer"):
        raise ValueError("Fault injection runs are separate from endurance qualification")
    return measured


def package(cold, warm, observations):
    mode = cold.get("photoMode")
    if mode not in MODES or warm.get("photoMode") != mode:
        raise ValueError("Export the same mode from the capture screen twice")
    cold_summary, warm_summary = run_summary(cold), run_summary(warm)
    key = cold_summary["profileIdentity"]
    if warm_summary["profileIdentity"] != key or key["pattern"].endswith(":physical=mixed"):
        raise ValueError("The two runs must use the same stream, request pattern and lens")
    if cold_summary["evidenceId"] == warm_summary["evidenceId"]:
        raise ValueError("Use two independent capture runs")
    for summary in (cold_summary, warm_summary):
        if summary["windowNs"] != 60_000_000_000 or not summary["completedWindow"]:
            raise ValueError("Use completed 60-second runs")
    record = {
        name: observations[name]
        for name in ("limits", "stopAndReopen", "sdrDelivery", "scene")
    }
    for optional in ("shutterWitnesses", "integrationRequired", "ultraHdrFileAndDisplayPassed", "rawLevels"):
        if optional in observations:
            record[optional] = observations[optional]
    return dict(record, schema=1, mode=mode, profileIdentity=key, cold=cold_summary, warm=warm_summary)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("cold", type=Path, help="report from the cold 60-second shot and SDR save")
    parser.add_argument("warm", type=Path, help="report from a warm repeat and SDR save")
    parser.add_argument("observations", type=Path, help="limits and measured scene observations")
    parser.add_argument("destination", type=Path, help="new acceptance JSON to import on the phone")
    args = parser.parse_args()
    try:
        result = package(load(args.cold), load(args.warm), load(args.observations))
        with args.destination.open("x", encoding="utf-8") as stream:
            json.dump(result, stream, indent=2, allow_nan=False)
            stream.write("\n")
    except (OSError, TypeError, ValueError, KeyError) as error:
        parser.exit(2, f"Cannot package acceptance: {error}\n")


if __name__ == "__main__":
    main()
