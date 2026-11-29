FROM python:3.13-slim
WORKDIR /app
COPY requirements-lock.txt ./
RUN pip install --no-cache-dir -r requirements-lock.txt
COPY app.py ./
EXPOSE 8091
CMD ["uvicorn","app:app","--host","0.0.0.0","--port","8091","--no-access-log"]
