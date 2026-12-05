def call(Map config = [:]) {
  def ns = config.namespace ?: 'default'
  def svc = config.serviceName ?: 'jenkins-demo-app'
  // Reuse the app's own Python interpreter instead of pulling a separate curl
  // image, and resolve the Service DNS name to prove routing works too.
  // Retry: right after a rollout, old pods can be Terminating but still report
  // phase=Running, and exec into them dies with exit code 137.
  sh """
    set -e
    ok=0
    for i in \$(seq 1 20); do
      POD=\$(kubectl get pod -n ${ns} -l app=${svc} --field-selector=status.phase=Running -o jsonpath='{.items[0].metadata.name}' 2>/dev/null || true)
      if [ -n "\$POD" ] && kubectl exec -n ${ns} "\$POD" -- python -c "import urllib.request; urllib.request.urlopen('http://${svc}/health', timeout=5)"; then
        echo "Smoke test passed via pod \$POD"
        ok=1
        break
      fi
      echo "Smoke attempt \$i failed (pod \$POD); retrying..."
      sleep 2
    done
    test "\$ok" = "1"
  """
}
