FROM python:3.12-slim
WORKDIR /analyst
ENV BACKEND_USE_REAL_MODEL=false
COPY requirements.lock .
RUN pip install --no-cache-dir -r requirements.lock
COPY . .
EXPOSE 8010
CMD ["python", "-m", "uvicorn", "worker_server:app", "--host", "0.0.0.0", "--port", "8010"]
