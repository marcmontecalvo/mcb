"""A companion's jobs that run in Java: one is started on the bot's body and watched
until it ends. What its snapshot means is the caller's (``companion_session``)."""

from __future__ import annotations

import time
from uuid import uuid4

from mclab import jobs_client

LOOK_S = 0.25  # a running job is looked at this often, as an idle body is


def run_job(bridge, kind: str, payload: dict, *, look, tell, sleep=time.sleep) -> dict:
    """Run ``kind`` on the bridge's body and return the snapshot it ended with.

    ``look`` polls the body before every read of the job: it raises for a stop, a
    threat or a death, and then the job is still running (``Session.halt`` ends it).
    ``tell`` gets the job's state at every read."""
    # its own id at every start: a re-run after a defence is a new Java job
    job_id = f"{kind}-{uuid4().hex[:12]}"
    jobs_client.start_job(
        bridge, job_id, kind, [bridge.body_id], replace=True, **payload
    )
    while True:
        look()
        snapshot = jobs_client.job_snapshot(bridge, job_id)
        tell(snapshot["state"])
        if snapshot["status"] != "RUNNING":
            return snapshot
        sleep(LOOK_S)
