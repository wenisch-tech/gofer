# Gofer Helm chart

Installs [Gofer](https://github.com/wenisch-tech/gofer), a self-extending binary catalog for air-gapped agents, served
over MCP and A2A.

```bash
helm install gofer oci://ghcr.io/wenisch-tech/helm-charts/gofer \
  --set env.S3_ENDPOINT_URL=http://minio.storage.svc:9000 \
  --set secrets.S3_ACCESS_KEY=... --set secrets.S3_SECRET_KEY=... \
  --set secrets.ADMIN_PASSWORD=...
```

Gofer needs an S3-compatible bucket. It creates the bucket on first start when it does not exist.

## What the chart deploys

| Object | Notes |
| --- | --- |
| Deployment | One replica, `Recreate` strategy. The embedded H2 database allows a single writer and MCP sessions live in memory. |
| Service | `ClusterIP` on 8080. |
| PersistentVolumeClaim | Holds requests, agents, statistics and the download signing key. Turn off with `persistence.enabled=false`; an `emptyDir` takes its place and everything is lost on restart. |
| ConfigMap / Secret | From `env` and `secrets`. Empty `env` values are left out. |
| Ingress | Optional. |

## Security context

The pod runs as UID/GID 65532 with `runAsNonRoot`, `allowPrivilegeEscalation: false`, all capabilities dropped, a
read-only root file system, the `RuntimeDefault` seccomp profile and no service account token. Gofer writes only to its
data directory (the PVC) and to `/tmp` (an `emptyDir`, see `tmp.sizeLimit`). Uploads are staged in `/tmp` before they
go to S3, so size it for your largest binary.

## Values

The values most installations touch:

| Value | Default | Meaning |
| --- | --- | --- |
| `env.S3_ENDPOINT_URL` | `""` | Your S3-compatible endpoint. Empty means AWS. |
| `env.S3_BUCKET` / `env.S3_PREFIX` | `gofer` / `binaries` | Where the binaries live. |
| `secrets.S3_ACCESS_KEY`, `secrets.S3_SECRET_KEY` | | Storage credentials. |
| `secrets.ADMIN_PASSWORD` | `admin` if unset | Change it. |
| `env.GOFER_PUBLIC_URL` | `""` | The address agents use; download links are built from it. |
| `env.GOFER_AI_ENABLED` and `env.SPRING_AI_OPENAI_*` | off | Describe binaries with an OpenAI-compatible model. Put the key in `secrets.SPRING_AI_OPENAI_API_KEY`. |
| `env.GOFER_INSECURE_SKIP_TLS_VERIFY` | `"true"` | Outbound TLS (S3, AI, OIDC) is not verified by default, as air-gapped sites usually use private CAs. Set `"false"` to verify, with `env.GOFER_EXTRA_CA_CERTS` for your own CA. |
| `env.GOFER_METRICS_PROMETHEUS_ENABLED` | `"false"` | Expose `/actuator/prometheus` without a login. |
| `existingSecrets` | `[]` | Existing Secrets imported as environment variables. |
| `persistence.*` | enabled, 1Gi | The data volume. |
| `tmp.sizeLimit` | `8Gi` | Scratch space for uploads. |
| `resources` | 512Mi / 1Gi | About 500Mi are needed at rest. |

Every setting is documented next to its default in [values.yaml](values.yaml).

## Ingress

Large uploads and long-lived MCP event streams need generous limits. For NGINX:

```yaml
ingress:
  enabled: true
  className: nginx
  annotations:
    nginx.ingress.kubernetes.io/proxy-body-size: "0"
    nginx.ingress.kubernetes.io/proxy-read-timeout: "3600"
    nginx.ingress.kubernetes.io/proxy-send-timeout: "3600"
    nginx.ingress.kubernetes.io/proxy-buffering: "off"
  hosts:
    - host: gofer.example.com
      paths:
        - path: /
          pathType: Prefix
```

Set `env.GOFER_PUBLIC_URL` to the same address so the download links point at it.
