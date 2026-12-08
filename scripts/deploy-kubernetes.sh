#!/usr/bin/env bash
set -euo pipefail

image_tag="$1"
context="${KUBE_CONTEXT:-my-bank}"
strimzi_version="${STRIMZI_VERSION:-1.3.1}"
timeout=10m
shared_values="${SHARED_VALUES_FILE:-helm/values-shared.yaml}"

common_helm_args=(--kube-context "$context" --namespace dev --wait --timeout "$timeout")
common_kubectl_args=(--context "$context" --namespace dev)

echo "Устанавливаем Strimzi $strimzi_version"
helm upgrade --install strimzi-cluster-operator oci://quay.io/strimzi-helm/strimzi-kafka-operator \
  "${common_helm_args[@]}" --create-namespace --version "$strimzi_version"

kubectl "${common_kubectl_args[@]}" wait --for=condition=Established --timeout="$timeout" \
  crd/kafkas.kafka.strimzi.io crd/kafkanodepools.kafka.strimzi.io crd/kafkatopics.kafka.strimzi.io

infra_chart="helm/my-bank-infra"
postgres="$(kubectl "${common_kubectl_args[@]}" get deployment/postgres --ignore-not-found -o name)"

if [[ -z "$postgres" ]]; then
  echo "Запускаем PostgreSQL перед первым запуском Keycloak"
  helm upgrade --install my-bank "$infra_chart" "${common_helm_args[@]}" \
    -f "$infra_chart/values-dev.yaml" -f "$shared_values" --set keycloak.enabled=false
fi

kubectl "${common_kubectl_args[@]}" rollout status deployment/postgres --timeout="$timeout"

echo "Устанавливаем инфраструктуру"

helm upgrade --install my-bank "$infra_chart" "${common_helm_args[@]}" \
  -f "$infra_chart/values-dev.yaml" -f "$shared_values"

kubectl "${common_kubectl_args[@]}" wait --for=condition=Ready --timeout="$timeout" \
  kafka.kafka.strimzi.io -l app.kubernetes.io/instance=my-bank

kubectl "${common_kubectl_args[@]}" wait --for=condition=Ready --timeout="$timeout" \
  kafkatopic.kafka.strimzi.io -l app.kubernetes.io/instance=my-bank

echo "Устанавливаем микросервисы с тегом $image_tag"

app_chart="helm/my-bank"

helm upgrade --install my-bank-app "$app_chart" "${common_helm_args[@]}" \
  -f "$app_chart/values-dev.yaml" -f "$shared_values" --set-string "global.imageTag=$image_tag"

if [[ "${2:-}" == "--run-test" ]]; then
  echo "Запускаем Helm-тест"
  helm test my-bank-app --kube-context "$context" --namespace dev --logs --timeout 5m
fi
