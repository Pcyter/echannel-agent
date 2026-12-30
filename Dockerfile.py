FROM python:3.12-slim

WORKDIR /app

COPY pyproject.toml ./
COPY pyagent ./pyagent

RUN pip install --no-cache-dir .

ENV PYTHONUNBUFFERED=1 \
    PYAGENT_ENV=local \
    PYAGENT_PROFILES=local \
    PYAGENT_PORT_GATEWAY=9080 \
    PYAGENT_PORT_INTERNAL=9081

EXPOSE 9080 9081

CMD ["python", "-m", "pyagent.main"]
