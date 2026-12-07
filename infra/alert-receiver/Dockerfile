FROM python:3.14.7-alpine
# Stdlib-only receiver needs no package installer or its vendored certificate dependency.
RUN python -m pip uninstall --yes pip
COPY scripts/alert_receiver.py /app/alert_receiver.py
USER 65534:65534
CMD ["python", "-B", "/app/alert_receiver.py"]
