# Running activity-service on Kubernetes

activity-service next to wallet-api on a local cluster. It needs two things from
outside its own manifests: **wallet-api's Service**, whose JWKS verifies tokens,
and **AWS** (SQS + DynamoDB), which locally is the LocalStack container from
wallet-api's compose.

```
┌──────────────────────────── cluster ────────────────────────────┐
│                                                                  │
│  Pods: wallet-api x2 ──outbox relay──┐                           │
│        ▲                              │                           │
│        │ GET /.well-known/jwks.json   │                           │
│  Pod: activity-service x1 ◄──SQS──┐   │                           │
│        │                          │   │                           │
└────────┼──────────────────────────┼───┼───────────────────────────┘
         │ DynamoDB                 │   ▼ EventBridge
         ▼                          host.docker.internal:4566
   LocalStack (docker compose, on your machine)
```

## Quick path

```bash
# 1. wallet-api first: its k8s/README.md (image, JWT key Secret, kubectl apply).

# 2. LocalStack on your machine (from the wallet-api repository): bus, rule, queue
docker compose --profile aws up -d localstack

# 3. Let wallet-api publish its events to that LocalStack (off by default)
kubectl set env deployment/wallet-api OUTBOX_RELAY_ENABLED=true \
  AWS_ENDPOINT_URL=http://host.docker.internal:4566 \
  AWS_ACCESS_KEY_ID=test AWS_SECRET_ACCESS_KEY=test

# 4. Build this image and apply the manifests (from this repository's root)
docker build -t activity-service:local .
kubectl apply -f k8s/
kubectl rollout status deployment/activity-service

# 5. Reach both services from your machine
kubectl port-forward svc/wallet-api 8080:8080
kubectl port-forward svc/activity-service 8081:8081
```

Get a token from wallet-api, make a deposit, then
`curl -H "Authorization: Bearer $TOKEN" localhost:8081/api/activity`.

`host.docker.internal` is how Docker Desktop pods reach your machine. On
minikube use `host.minikube.internal`; on kind, run LocalStack in the cluster or
use the host's IP.

## What each file does

| File          | Objects                 | Purpose |
|---------------|-------------------------|---------|
| `config.yaml` | ConfigMap, Secret       | JWKS URL, queue, table, LocalStack endpoint and its dummy credentials |
| `api.yaml`    | Deployment, Service     | One replica with health probes and metrics on the management port (8091) |

## Why one replica

SQS gives each message to one consumer, and the live feed (SSE) only sees what
its own pod consumed. With two replicas, a user connected to pod A would miss the
events pod B consumed. The REST endpoint would still be correct, because it reads
DynamoDB, but the live feed would not. Scaling out needs a shared fan-out first:
an SNS topic with a queue per replica, or Redis pub/sub.

## Clean up

```bash
kubectl delete -f k8s/
```

## Beyond a local cluster

- Use real SQS and DynamoDB: drop `AWS_ENDPOINT_URL` and `ACTIVITY_CREATE_TABLE`,
  and give the pod an IAM role (IRSA / EKS Pod Identity) instead of the Secret.
- Create the queue, the EventBridge rule and the table with infrastructure code.
