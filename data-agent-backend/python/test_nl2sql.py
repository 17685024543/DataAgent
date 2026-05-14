import requests
import json

try:
    r = requests.post('http://localhost:8000/api/agent/nl2sql',
        json={'query': '查询教师总人数', 'agentId': '5'},
        timeout=120)
    print(f'Status: {r.status_code}')
    if r.status_code == 200:
        data = r.json()
        print(f'SQL: {data.get("sql", "N/A")}')
    else:
        print(f'Body: {r.text[:1000]}')
except Exception as e:
    print(f'Error: {e}')
