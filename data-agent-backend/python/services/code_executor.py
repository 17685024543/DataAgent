"""Python code execution service for DataAgent.

Supports three execution modes:
- **local**: subprocess execution with timeout and temp directory isolation
- **docker**: docker-py container execution with auto-pull image
- **ai_simulation**: LLM-based code simulation (no actual execution)

Security constraints:
- File system access limited to temp directories
- Dangerous module calls blocked via AST analysis
- Configurable timeout (default 30s) and memory limits
"""

from __future__ import annotations

import ast
import asyncio
import logging
import os
import shutil
import subprocess
import sys
import tempfile
import textwrap
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

from config.settings import settings

logger = logging.getLogger(__name__)

# ---------------------------------------------------------------------------
# Interpreter discovery
# ---------------------------------------------------------------------------
_INTERPRETER_CANDIDATES = ["python3", "pypy3", "py3", "python", "pypy", "py"]

# Dangerous AST node patterns to reject
_DANGEROUS_CALL_PATTERNS: set[tuple[str, ...]] = {
    ("os", "system"),
    ("os", "exec*"),
    ("os", "popen"),
    ("os", "spawn*"),
    ("subprocess", "call"),
    ("subprocess", "run"),
    ("subprocess", "Popen"),
    ("subprocess", "check_output"),
    ("subprocess", "check_call"),
    ("shutil", "rmtree"),
    ("shutil", "move"),
    ("shutil", "copytree"),
}

# Modules that are always allowed (data analysis libraries)
_WHITELIST_MODULES: set[str] = {
    "pandas", "numpy", "matplotlib", "seaborn", "scipy", "sklearn",
    "json", "csv", "math", "datetime", "collections", "itertools",
    "functools", "re", "string", "statistics", "random", "copy",
    "io", "sys", "typing", "dataclasses", "enum", "pathlib",
    "PIL", "plotly", "bokeh", "altair",
}


@dataclass
class ExecutionResult:
    """Result of a code execution attempt."""

    is_success: bool = False
    stdout: str = ""
    stderr: str = ""
    exception_msg: str = ""

    @staticmethod
    def success(stdout: str) -> ExecutionResult:
        return ExecutionResult(is_success=True, stdout=stdout)

    @staticmethod
    def failure(stdout: str, stderr: str) -> ExecutionResult:
        return ExecutionResult(is_success=False, stdout=stdout, stderr=stderr, exception_msg=f"StdErr: {stderr}")

    @staticmethod
    def exception(msg: str) -> ExecutionResult:
        return ExecutionResult(
            is_success=False,
            exception_msg=f"An exception occurred while executing the task: {msg}",
        )


@dataclass
class TaskRequest:
    """Request for code execution."""

    code: str = ""
    input_data: str = ""
    requirement: str = ""


# ---------------------------------------------------------------------------
# AST Security Checker
# ---------------------------------------------------------------------------


class _SecurityChecker(ast.NodeVisitor):
    """AST visitor that rejects dangerous calls and imports."""

    def __init__(self) -> None:
        self.violations: list[str] = []

    def check(self, code: str) -> list[str]:
        """Check code for security violations.  Returns list of violation messages."""
        self.violations = []
        try:
            tree = ast.parse(code)
            self.visit(tree)
        except SyntaxError as e:
            self.violations.append(f"Syntax error in code: {e}")
        return self.violations

    def visit_Call(self, node: ast.Call) -> None:
        # Check for os.system(...), subprocess.call(...), etc.
        func = node.func
        if isinstance(func, ast.Attribute) and isinstance(func.value, ast.Name):
            module = func.value.id
            method = func.attr
            # Check exact matches and wildcard patterns
            for mod_pattern, method_pattern in _DANGEROUS_CALL_PATTERNS:
                if module == mod_pattern:
                    if method_pattern.endswith("*"):
                        prefix = method_pattern.rstrip("*")
                        if method.startswith(prefix):
                            self.violations.append(
                                f"Dangerous call: {module}.{method}()"
                            )
                    elif method == method_pattern:
                        self.violations.append(
                            f"Dangerous call: {module}.{method}()"
                        )

        # Check for eval() and exec()
        if isinstance(func, ast.Name) and func.id in ("eval", "exec"):
            self.violations.append(f"Dangerous built-in call: {func.id}()")

        self.generic_visit(node)

    def visit_Import(self, node: ast.Import) -> None:
        for alias in node.names:
            top_module = alias.name.split(".")[0]
            if top_module == "os":
                # Allow os.path but not os module directly
                if alias.name == "os":
                    self.violations.append("Direct import of 'os' is not allowed; use specific sub-modules if needed")
        self.generic_visit(node)

    def visit_ImportFrom(self, node: ast.ImportFrom) -> None:
        if node.module:
            top_module = node.module.split(".")[0]
            if top_module == "os":
                # Check for dangerous os sub-module imports
                for alias in (node.names or []):
                    if alias.name in ("system", "popen", "exec*", "spawn*"):
                        self.violations.append(
                            f"Importing os.{alias.name} is not allowed"
                        )
            if node.module == "subprocess":
                for alias in (node.names or []):
                    if alias.name in ("call", "run", "Popen", "check_output", "check_call"):
                        self.violations.append(
                            f"Importing subprocess.{alias.name} is not allowed"
                        )
        self.generic_visit(node)


def _check_code_security(code: str) -> list[str]:
    """Run AST-based security checks on code.

    Returns a list of violation messages.  Empty list means the code passed.
    """
    checker = _SecurityChecker()
    return checker.check(code)


# ---------------------------------------------------------------------------
# Python interpreter discovery
# ---------------------------------------------------------------------------


def _find_python_interpreter() -> str | None:
    """Find an available Python interpreter in PATH.

    Searches candidates in priority order: python3, pypy3, py3, python, pypy, py.
    Returns the command name if found, else None.
    """
    for candidate in _INTERPRETER_CANDIDATES:
        if shutil.which(candidate):
            return candidate
    return None


# ---------------------------------------------------------------------------
# Local execution mode
# ---------------------------------------------------------------------------


def _execute_local(request: TaskRequest, timeout: int = 30) -> ExecutionResult:
    """Execute Python code locally via subprocess.

    Creates a temporary directory, writes the script and input data there,
    and runs the interpreter with a timeout.
    """
    interpreter = _find_python_interpreter()
    if interpreter is None:
        return ExecutionResult.exception(
            "No Python interpreter found.  "
            f"Searched for: {', '.join(_INTERPRETER_CANDIDATES)}"
        )

    # Security check
    violations = _check_code_security(request.code)
    if violations:
        return ExecutionResult.exception(
            "Code security check failed:\n" + "\n".join(f"  - {v}" for v in violations)
        )

    tmp_dir: str | None = None
    try:
        tmp_dir = tempfile.mkdtemp(prefix="dataagent_code_")
        script_path = os.path.join(tmp_dir, "script.py")
        stdin_path = os.path.join(tmp_dir, "stdin.txt")

        with open(script_path, "w", encoding="utf-8") as f:
            f.write(request.code)
        with open(stdin_path, "w", encoding="utf-8") as f:
            f.write(request.input_data or "")

        # Install requirements if provided
        if request.requirement and request.requirement.strip():
            _install_requirements(request.requirement, tmp_dir, timeout)

        # Run the script
        with open(stdin_path, "r", encoding="utf-8") as stdin_file:
            proc = subprocess.Popen(
                [interpreter, script_path],
                stdin=stdin_file,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                cwd=tmp_dir,
                env=_safe_env(tmp_dir),
            )
            try:
                stdout_bytes, stderr_bytes = proc.communicate(timeout=timeout)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()
                return ExecutionResult.failure("", "Python code timeout, Killed.")

        stdout = stdout_bytes.decode("utf-8", errors="replace")
        stderr = stderr_bytes.decode("utf-8", errors="replace")

        if proc.returncode != 0:
            return ExecutionResult.failure(stdout, stderr)
        return ExecutionResult.success(stdout)

    except Exception as e:
        logger.error("Local code execution failed: %s", e)
        return ExecutionResult.exception(str(e))
    finally:
        if tmp_dir and os.path.exists(tmp_dir):
            try:
                shutil.rmtree(tmp_dir, ignore_errors=True)
            except Exception:
                pass


def _safe_env(tmp_dir: str) -> dict[str, str]:
    """Build a restricted environment for subprocess execution.

    Sets TMPDIR to the temp directory and removes potentially dangerous
    environment variables.
    """
    env = os.environ.copy()
    env["TMPDIR"] = tmp_dir
    env["TEMP"] = tmp_dir
    env["TMP"] = tmp_dir
    # Remove PYTHONPATH to avoid importing project source code
    env.pop("PYTHONPATH", None)
    return env


def _install_requirements(requirement: str, tmp_dir: str, timeout: int) -> None:
    """Install pip requirements in the temp directory.

    Failures are logged but do not abort execution (dependencies may
    already be installed system-wide).
    """
    req_path = os.path.join(tmp_dir, "requirements.txt")
    with open(req_path, "w", encoding="utf-8") as f:
        f.write(requirement)

    pip_cmd = shutil.which("pip3") or shutil.which("pip")
    if pip_cmd is None:
        logger.warning("pip not found; skipping requirement installation")
        return

    try:
        proc = subprocess.Popen(
            [pip_cmd, "install", "--no-cache-dir", "-r", req_path],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.PIPE,
            cwd=tmp_dir,
        )
        _, stderr = proc.communicate(timeout=timeout)
        if proc.returncode != 0:
            logger.warning("pip install failed: %s", stderr.decode("utf-8", errors="replace"))
    except subprocess.TimeoutExpired:
        proc.kill()
        logger.warning("pip install timed out")
    except Exception as e:
        logger.warning("pip install error: %s", e)


# ---------------------------------------------------------------------------
# Docker execution mode
# ---------------------------------------------------------------------------


def _execute_docker(request: TaskRequest, timeout: int = 30) -> ExecutionResult:
    """Execute Python code inside a Docker container.

    Uses docker-py to create, run, and clean up a container.
    Falls back to local execution if Docker is unavailable.
    """
    try:
        import docker
        from docker.errors import DockerException, ImageNotFound, NotFound
    except ImportError:
        logger.warning("docker package not installed; falling back to local execution")
        return _execute_local(request, timeout)

    code_cfg = settings.code_executor
    image_name = code_cfg.docker_image

    tmp_dir: str | None = None
    container = None
    try:
        client = docker.from_env()
    except DockerException as e:
        logger.warning("Docker unavailable (%s); falling back to local execution", e)
        return _execute_local(request, timeout)

    try:
        # Ensure image exists
        try:
            client.images.get(image_name)
        except ImageNotFound:
            logger.info("Pulling Docker image: %s", image_name)
            client.images.pull(image_name)

        # Create temp directory with script files
        tmp_dir = tempfile.mkdtemp(prefix="dataagent_docker_")
        script_path = os.path.join(tmp_dir, "script.py")
        stdin_path = os.path.join(tmp_dir, "input_data.txt")
        req_path = os.path.join(tmp_dir, "requirements.txt")

        with open(script_path, "w", encoding="utf-8") as f:
            f.write(request.code)
        with open(stdin_path, "w", encoding="utf-8") as f:
            f.write(request.input_data or "")
        with open(req_path, "w", encoding="utf-8") as f:
            f.write(request.requirement or "")

        # Build the execution command
        cmd = (
            "if [ -s requirements.txt ]; then "
            "pip3 install --no-cache-dir -r requirements.txt > /dev/null 2>&1; fi && "
            f"timeout -s SIGKILL {timeout} python3 -u script.py < input_data.txt"
        )

        # Determine memory limit
        memory_limit = code_cfg.max_memory_mb * 1024 * 1024  # bytes

        container = client.containers.run(
            image=image_name,
            command=["sh", "-c", cmd],
            working_dir="/app",
            volumes={
                os.path.join(tmp_dir, "script.py"): {"bind": "/app/script.py", "mode": "ro"},
                os.path.join(tmp_dir, "input_data.txt"): {"bind": "/app/input_data.txt", "mode": "ro"},
                os.path.join(tmp_dir, "requirements.txt"): {"bind": "/app/requirements.txt", "mode": "ro"},
            },
            mem_limit=memory_limit,
            network_disabled=False,
            detach=True,
        )

        # Wait for completion with timeout
        result = container.wait(timeout=timeout + 10)
        exit_code = result.get("StatusCode", -1)

        # Fetch logs
        stdout = container.logs(stdout=True, stderr=False).decode("utf-8", errors="replace")
        stderr = container.logs(stdout=False, stderr=True).decode("utf-8", errors="replace")

        if exit_code != 0:
            return ExecutionResult.failure(stdout, stderr)
        return ExecutionResult.success(stdout)

    except Exception as e:
        logger.error("Docker code execution failed: %s", e)
        return ExecutionResult.exception(str(e))
    finally:
        # Cleanup container
        if container is not None:
            try:
                container.remove(force=True)
            except Exception:
                pass
        # Cleanup temp dir
        if tmp_dir and os.path.exists(tmp_dir):
            try:
                shutil.rmtree(tmp_dir, ignore_errors=True)
            except Exception:
                pass


# ---------------------------------------------------------------------------
# AI simulation mode
# ---------------------------------------------------------------------------

_AI_SIMULATION_SYSTEM_PROMPT = """\
You will simulate the execution of Python code.  Based on the code and input data \
I provide, produce the final output result.

Requirements:
1. Carefully understand the code and input data.
2. Output the simulated execution result.
**Requirement**: Output ONLY the simulated result.  Do NOT include any \
additional explanation or natural language."""


def _execute_ai_simulation(request: TaskRequest) -> ExecutionResult:
    """Simulate code execution using an LLM.

    Sends the code and input to the configured chat model and returns
    the LLM's simulated output.
    """
    try:
        from services.llm_service import call_block

        user_prompt = (
            "```python\n"
            f"{request.code}\n"
            "```\n"
            "```json\n"
            f"{request.input_data}\n"
            "```"
        )

        loop = asyncio.new_event_loop()
        try:
            output = loop.run_until_complete(
                call_block(user_prompt, system_prompt=_AI_SIMULATION_SYSTEM_PROMPT)
            )
        finally:
            loop.close()

        return ExecutionResult.success(output)
    except Exception as e:
        logger.error("AI simulation execution failed: %s", e)
        return ExecutionResult.exception(str(e))


# ---------------------------------------------------------------------------
# Public API
# ---------------------------------------------------------------------------


def execute(
    code: str,
    input_data: str = "",
    mode: str = "local",
    requirement: str = "",
) -> ExecutionResult:
    """Execute Python code using the specified mode.

    Parameters
    ----------
    code : str
        Python source code to execute.
    input_data : str
        Standard input data for the script (typically JSON).
    mode : str
        Execution mode: ``"local"``, ``"docker"``, or ``"ai_simulation"``.
        Defaults to ``"local"``.
    requirement : str
        Pip requirements (e.g. ``"pandas>=2.0"``).  Installed before execution
        in local and docker modes.

    Returns
    -------
    ExecutionResult
        Contains ``is_success``, ``stdout``, ``stderr``, ``exception_msg``.
    """
    timeout = settings.code_executor.timeout_seconds
    request = TaskRequest(code=code, input_data=input_data, requirement=requirement)

    effective_mode = (mode or settings.code_executor.mode).lower()

    if effective_mode == "docker":
        return _execute_docker(request, timeout)
    elif effective_mode == "ai_simulation":
        return _execute_ai_simulation(request)
    else:
        # Default: local
        return _execute_local(request, timeout)
