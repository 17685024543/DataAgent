# DataAgent Deployment Guide

## Prerequisites

- Java 17+
- Python 3.11+
- MySQL 8.0+
- Docker & Docker Compose (optional)

## Quick Start with Docker Compose

```bash
cd data-agent-backend

# Copy and edit environment variables
cp .env.example .env

# Start all services
docker-compose up -d

# Check status
docker-compose ps
```

Services will be available at:
- Java Backend: http://localhost:8065
- Python Agent: http://localhost:8000
- MySQL: localhost:3306

## Manual Start

### 1. Database Setup

```bash
mysql -u root -p < ../data-agent-management/src/main/resources/sql/schema.sql
```

### 2. Java Backend

```bash
cd ..
./mvnw clean package -DskipTests
cd data-agent-backend
java -jar target/*.jar --spring.profiles.active=default
```

### 3. Python Agent

```bash
cd python

# Install dependencies
pip install -e .

# Start server
uvicorn api.main:app --host 0.0.0.0 --port 8000
```

## Configuration Reference

### Java Backend

Edit `src/main/resources/application.yml` or set environment variables:

| Variable | Description | Default |
|----------|-------------|---------|
| `DATA_AGENT_DATASOURCE_URL` | MySQL connection URL | `jdbc:mysql://127.0.0.1:3306/saa_data_agent` |
| `DATA_AGENT_DATASOURCE_USERNAME` | DB username | `root` |
| `DATA_AGENT_DATASOURCE_PASSWORD` | DB password | - |
| `OPENAI_API_KEY` | LLM API key | - |

### Python Agent

Edit `python/config/settings.yaml` or use environment variables with `DATA_AGENT_` prefix:

| Variable | Description | Default |
|----------|-------------|---------|
| `DATA_AGENT_DATABASE_URL` | SQLAlchemy URL | `mysql+pymysql://root:root@127.0.0.1:3306/saa_data_agent` |
| `OPENAI_API_KEY` | LLM API key | - |
| `OPENAI_BASE_URL` | API base URL | `https://api.openai.com/v1` |

## Common Issues

### Connection Refused

Ensure MySQL is running and accessible. Check credentials in `.env`.

### Port Already in Use

Change ports in `docker-compose.yml` or stop conflicting services:

```bash
# Find process using port
lsof -i :8065
```

### Python Dependencies Fail

Install build tools:

```bash
# Ubuntu/Debian
apt-get install gcc python3-dev

# macOS
xcode-select --install
```

### Database Not Initializing

Set `spring.sql.init.mode=always` in application.yml or use H2 profile for development:

```bash
java -jar target/*.jar --spring.profiles.active=h2
```
