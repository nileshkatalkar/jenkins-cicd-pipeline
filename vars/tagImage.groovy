def call(Map config = [:]) {
  def registry = config.registry ?: 'ghcr.io/your-org'
  def name = config.imageName ?: 'jenkins-demo-app'
  def sha = (env.GIT_COMMIT ?: 'local').take(7)
  return "${registry}/${name}:${sha}"
}
