def call(Map config = [:]) {
  def ns = config.namespace ?: 'default'
  def svc = config.serviceName ?: 'jenkins-demo-app'
  sh """
    kubectl run smoke-${BUILD_NUMBER} \
      --rm -i --restart=Never \
      --image=curlimages/curl:8.11.0 \
      -n ${ns} \
      -- curl -fsS http://${svc}/health
  """
}
