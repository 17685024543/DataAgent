import sys
sys.path.insert(0, 'F:/workspace/AI/DataAgent-main/data-agent-backend/python')
from api.schemas import GraphRequest
body = GraphRequest(query='test', agentId='5')
print(body)
print("OK")
