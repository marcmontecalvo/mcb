"""Which chat backends of config/backends.json a bot may talk with."""

import json

import pytest

from mclab.llm_chat import ChatError, backend_spec, chat_url


def config(tmp_path, **spec):
    base = {
        "name": "t",
        "kind": "chat",
        "enabled": True,
        "root": "http://10.0.0.1:4000/v1/",
        "model": "qwen",
        "key_env": "TEST_CHAT_KEY",
    }
    path = tmp_path / "backends.json"
    path.write_text(json.dumps({"backends": [{**base, **spec}]}))
    return path


def test_a_backend_is_found_by_name(tmp_path):
    spec = backend_spec("t", config_path=config(tmp_path))
    assert spec["model"] == "qwen" and spec["key_env"] == "TEST_CHAT_KEY"
    assert chat_url(spec) == "http://10.0.0.1:4000/v1/chat/completions"


@pytest.mark.parametrize(
    ("changed", "why"),
    [
        ({"name": "other"}, "unknown"),
        ({"enabled": False}, "disabled"),
        ({"kind": "systemone"}, "not a chat"),
        ({"reasoning_effort": "extreme"}, "unsupported"),
    ],
)
def test_a_backend_that_cannot_be_used_says_why(tmp_path, changed, why):
    with pytest.raises(ChatError, match=why):
        backend_spec("t", config_path=config(tmp_path, **changed))


def test_a_config_that_cannot_be_read_is_an_error(tmp_path):
    with pytest.raises(ChatError, match="unreadable"):
        backend_spec("t", config_path=tmp_path / "none.json")


def test_the_real_backends_can_be_used():
    # This server answers 400 to enable_thinking=False.
    atom = backend_spec("atom-qwen-chat")
    assert chat_url(atom) == "http://10.10.70.3:8000/v1/chat/completions"
    assert "enable_thinking" not in atom and atom["reasoning_effort"] == "low"
    assert backend_spec("gpu-docker-qwen3")["reasoning_effort"] == "none"
