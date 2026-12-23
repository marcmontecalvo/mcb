import pytest

from mclab.recorder import exclusive_run


def test_active_runner_lock_cannot_be_stolen_and_releases_on_exit(tmp_path):
    path = tmp_path / "runner.lock"
    with exclusive_run(path):
        with pytest.raises(RuntimeError, match="runner is active"):
            with exclusive_run(path):
                pytest.fail("Concurrent runner admitted")
    with exclusive_run(path):
        pass
