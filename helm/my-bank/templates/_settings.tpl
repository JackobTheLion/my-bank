{{- define "my-bank.kafka.bootstrapServers" -}}
{{- printf "%s-kafka-bootstrap:9092" .Values.global.kafka.clusterName -}}
{{- end -}}

{{- define "my-bank.keycloak.issuer" -}}
{{- printf "%s/realms/my-bank" (trimSuffix "/" .Values.global.keycloakPublicUrl) -}}
{{- end -}}
