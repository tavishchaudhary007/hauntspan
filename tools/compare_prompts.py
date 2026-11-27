"""Writes the prompts the Python ghost doctor builds, so the Worker test can check its port is exact.

    python tools/compare_prompts.py build/prompts.json
    node worker/ghost_doctor/test_worker.mjs build/prompts.json
"""
import json
import os
import sys

sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "lambda", "ghost_doctor"))
import index  # noqa: E402
import ghost_chat  # noqa: E402

NARRATION = {"age": 30.25, "range": "29.0-33.5", "pace": 1.125,
             "perMetricYears": {"sleep_duration": 1.5, "steps": -0.04, "vo2max": 0, "resting_hr": -2.25,
                                "t1": 0.15, "t2": 1.45, "t3": -0.25, "t4": 2.35, "t5": -0.05, "t6": 7},
             "notableEvents": ["late night \u2014 3 spikes", "big run"]}
CHAT = {"action": "chat", "question": "  Why   am I older? ",
        "history": [{"role": "user", "text": "hi"}, {"role": "user", "text": "  again "},
                    {"role": "ghost", "text": "Boo."}, {"role": "other", "text": ""}],
        "summary": dict(NARRATION, extra="dropped")}

question = ghost_chat._clean_text(CHAT["question"], ghost_chat.MAX_QUESTION_CHARS + 1)
out = {
    "narration_payload": NARRATION,
    "narration_prompt": index.build_prompt(NARRATION),
    "chat_payload": CHAT,
    "chat_contents": ghost_chat.build_contents(question, CHAT["history"], ghost_chat.sanitize_summary(CHAT["summary"])),
    "system_prompt": ghost_chat.SYSTEM_PROMPT,
}
os.makedirs(os.path.dirname(os.path.abspath(sys.argv[1])), exist_ok=True)
with open(sys.argv[1], "w", encoding="utf-8") as f:
    json.dump(out, f, ensure_ascii=False, indent=1)
print("wrote", sys.argv[1])
