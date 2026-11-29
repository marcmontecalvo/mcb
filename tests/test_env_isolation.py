"""The suite's environment is restored after every test (tests/conftest.py).

A script's ``main()`` that pins ``MCLAB_INSTANCE`` (arena-hunt, combat-trial,
mcplay) is right for a CLI, but run in-process by a test it used to leak into
every later test and the subprocesses they start. These two run in file order.
"""

import os

PROBE = "MCB_TEST_ENV_LEAK_PROBE"
OUTER_INSTANCE = os.environ.get("MCLAB_INSTANCE")  # as the suite was started


def test_a_test_may_write_the_environment_directly():
    assert PROBE not in os.environ
    os.environ[PROBE] = "leaked"
    os.environ["MCLAB_INSTANCE"] = "leaked"


def test_the_next_test_does_not_see_it():
    assert PROBE not in os.environ
    assert os.environ.get("MCLAB_INSTANCE") == OUTER_INSTANCE
