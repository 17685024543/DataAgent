import requests
import json

# Test with different model names
for model in ["mimo-v2.5pro", "mimo-v2.5-pro", "MiMo-v2.5-pro"]:
    try:
        r = requests.post('https://token-plan-cn.xiaomimimo.com/v1/chat/completions',
            headers={
                'Authorization': 'Bearer tp-cnppuuph8f7nowrisdbjvbcb12o53fw8nfvfb20thc7ht8wj',
                'Content-Type': 'application/json'
            },
            json={
                'model': model,
                'messages': [{'role': 'user', 'content': 'hello'}],
                'max_tokens': 10
            },
            timeout=30)
        print(f'Model: {model}, Status: {r.status_code}, Body: {r.text[:200]}')
    except Exception as e:
        print(f'Model: {model}, Error: {e}')
