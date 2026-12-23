{{/*
Expand the name of the chart.
*/}}
{{- define "enterprise-sso.name" -}}
{{- default .Chart.Name .Values.nameOverride | trunc 63 | trimSuffix "-" }}
{{- end }}

{{/*
Create a default fully qualified app name.
*/}}
{{- define "enterprise-sso.fullname" -}}
{{- if .Values.fullnameOverride }}
{{- .Values.fullnameOverride | trunc 63 | trimSuffix "-" }}
{{- else }}
{{- $name := default .Chart.Name .Values.nameOverride }}
{{- if contains $name .Release.Name }}
{{- .Release.Name | trunc 63 | trimSuffix "-" }}
{{- else }}
{{- printf "%s-%s" .Release.Name $name | trunc 63 | trimSuffix "-" }}
{{- end }}
{{- end }}
{{- end }}

{{/*
Create chart name and version as used by the chart label.
*/}}
{{- define "enterprise-sso.chart" -}}
{{- printf "%s-%s" .Chart.Name .Chart.Version | replace "+" "_" | trunc 63 | trimSuffix "-" }}
{{- end }}

{{/*
Common labels shared across all objects.
*/}}
{{- define "enterprise-sso.labels" -}}
helm.sh/chart: {{ include "enterprise-sso.chart" . }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
app.kubernetes.io/part-of: enterprise-sso
app.kubernetes.io/instance: {{ .Release.Name }}
app.kubernetes.io/version: {{ .Chart.AppVersion | quote }}
sso.enterprise.io/topology-scope: {{ .Values.global.topologyScope | quote }}
{{- end }}

{{/*
Component selector labels. Usage: include "enterprise-sso.selectorLabels" (dict "root" . "component" "keycloak")
*/}}
{{- define "enterprise-sso.selectorLabels" -}}
app.kubernetes.io/name: {{ include "enterprise-sso.name" .root }}
app.kubernetes.io/instance: {{ .root.Release.Name }}
app.kubernetes.io/component: {{ .component }}
{{- end }}

{{/*
Component full name. Usage: include "enterprise-sso.componentName" (dict "root" . "component" "keycloak")
*/}}
{{- define "enterprise-sso.componentName" -}}
{{- printf "%s-%s" (include "enterprise-sso.fullname" .root) .component | trunc 63 | trimSuffix "-" }}
{{- end }}

{{/*
Standard zone topologySpreadConstraints for HA components.
*/}}
{{- define "enterprise-sso.topologySpreadConstraints" -}}
- maxSkew: {{ .root.Values.global.topologySpread.maxSkew }}
  topologyKey: {{ .root.Values.global.topologySpread.topologyKey }}
  whenUnsatisfiable: {{ .root.Values.global.topologySpread.whenUnsatisfiable }}
  labelSelector:
    matchLabels:
      {{- include "enterprise-sso.selectorLabels" (dict "root" .root "component" .component) | nindent 6 }}
{{- end }}
