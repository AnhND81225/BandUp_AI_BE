"""Manage only image tags owned by one disposable BandUp Compose run."""
import re
import subprocess
import sys

PROJECT = re.compile(r"bandup-(?:check|ready-check|paid-check|rag-sim)-[0-9a-f]{8}")
REPOSITORIES = frozenset({
    "gateway", "practice-service", "assessment-service", "ai-tutor-service",
    "learning-profile-service", "content-service", "alert-receiver", "postgres-vector", "frontend",
})


def configure_images(env, project):
    if not PROJECT.fullmatch(project):
        raise ValueError("Expected an isolated BandUp test project")
    env.update(REGISTRY_PREFIX="bandup-check", IMAGE_TAG=project)


def remove_run_images(env, project):
    """Called only after successful down. Never force removal or prune parent layers."""
    if (not PROJECT.fullmatch(project) or env.get("IMAGE_TAG") != project
            or env.get("REGISTRY_PREFIX") != "bandup-check"):
        return False
    # Do not forward the Compose environment (including provider keys) to image commands.
    client = {k: env[k] for k in ("HOME", "PATH", "DOCKER_CONFIG", "DOCKER_HOST", "DOCKER_CONTEXT", "TMPDIR") if k in env}

    def docker(*args):
        return subprocess.run(["docker", *args], env=client, capture_output=True,
                              check=True, text=True, timeout=60).stdout.splitlines()

    try:
        refs = docker("image", "ls", "--filter", "reference=bandup-check/*:" + project,
                      "--format", "{{.Repository}}:{{.Tag}}")
        allowed = {"bandup-check/" + name + ":" + project for name in REPOSITORIES}
        referenced = set(docker("ps", "-a", "--format", "{{.Image}}"))
        for ref in sorted(set(refs) & allowed):
            if ref in referenced:
                print("Keeping a referenced test image for " + project, file=sys.stderr)
                continue
            docker("image", "rm", "--no-prune", ref)
        return True
    except (OSError, subprocess.SubprocessError):
        print("Test image cleanup incomplete for " + project, file=sys.stderr)
        return False
