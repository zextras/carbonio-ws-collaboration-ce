// Generated from the packaged template by carbonio-ws-collaboration-setup and, in the sidecar image,
// at container start: local edits to this file are overwritten.
// To change the values, set them in /etc/zextras/service-discover/carbonio-ws-collaboration.env
// (KEY=value lines; in the sidecar image, container environment variables).
// Invalid values fall back to the defaults printed at the end of carbonio-ws-collaboration-setup.

{{ $duration := "^([0-9]+(ns|us|ms|s|m|h))+$" -}}
{{ $check_timeout := "1s" }}{{ if env "CHECK_TIMEOUT" | regexMatch $duration }}{{ $check_timeout = env "CHECK_TIMEOUT" }}{{ end -}}
{{ $check_interval := "5s" }}{{ if env "CHECK_INTERVAL" | regexMatch $duration }}{{ $check_interval = env "CHECK_INTERVAL" }}{{ end -}}
services {
  checks = [
    {
      http     = "http://127.78.0.4:10000/health/live"
      method   = "GET"
      timeout  = "{{ $check_timeout }}"
      interval = "{{ $check_interval }}"
    }
  ]

  connect {
    sidecar_service {
      proxy {
        local_service_address = "127.78.0.4"
        upstreams = [
          {
            destination_name   = "carbonio-storages"
            local_bind_address = "127.78.0.4"
            local_bind_port    = 20000
          },
          {
            destination_name   = "carbonio-user-management"
            local_bind_address = "127.78.0.4"
            local_bind_port    = 20001
          },
          {
            destination_name   = "carbonio-preview"
            local_bind_address = "127.78.0.4"
            local_bind_port    = 20002
          },
          {
            destination_name   = "carbonio-ws-collaboration-db"
            local_bind_address = "127.78.0.4"
            local_bind_port    = 20003
          },
          {
            destination_name   = "carbonio-message-broker"
            local_bind_address = "127.78.0.4"
            local_bind_port    = 20005
          },
          {
            destination_name   = "carbonio-videoserver"
            local_bind_address = "127.78.0.4"
            local_bind_port    = 20006
          },
          {
            destination_name   = "carbonio-message-dispatcher-db"
            local_bind_address = "127.78.0.4"
            local_bind_port    = 20012
          }
        ]
      }
    }
  }

  {{- $localIp := env "LOCAL_IP" }}
  {{- $service_id_path := printf "carbonio-ws-collaboration/meta/%s/service_id" $localIp }}
  {{- $service_id := (key $service_id_path) }}
  meta = {
    service_id = "{{ $service_id }}"
  }

  name = "carbonio-ws-collaboration"
  port = 10000
}
