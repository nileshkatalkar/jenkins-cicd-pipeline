def call(Map config = [:]) {
  def ns = config.namespace ?: 'default'
  def svc = config.serviceName ?: 'jenkins-demo-app'
  // Reuse the app's own Python interpreter instead of pulling a separate curl
  // image, and resolve the Service DNS name to prove routing works too.
  sh """
    set -e
    POD=\$(kubectl get pod -n ${ns} -l app=${svc} --field-selector=status.phase=Running -o jsonpath='{.items[0].metadata.name}')
    test -n "\$POD"
    kubectl exec -n ${ns} "\$POD" -- python -c "import urllib.request; urllib.request.urlopen('http://${svc}/health', timeout=5)"
  """
}
