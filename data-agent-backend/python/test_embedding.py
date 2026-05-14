import requests

r = requests.post('https://dashscope.aliyuncs.com/compatible-mode/v1/embeddings',
    headers={
        'Authorization': 'Bearer sk-7b28385e73d24c9793c673be59e24a96',
        'Content-Type': 'application/json'
    },
    json={
        'model': 'text-embedding-v4',
        'input': 'test'
    },
    timeout=30)
print(f'Status: {r.status_code}')
print(f'Body: {r.text[:300]}')
