@Library('devops-shared-lib') _

pipeline {
  agent { label 'linux-docker' }

  options {
    buildDiscarder(logRotator(numToKeepStr: '15', artifactNumToKeepStr: '5'))
    timeout(time: 20, unit: 'MINUTES')
    disableConcurrentBuilds()
  }

  parameters {
    choice(name: 'TARGET_ENV', choices: ['staging', 'production'], description: 'Deployment target')
    booleanParam(name: 'RUN_SONAR', defaultValue: false, description: 'Enable SonarQube static analysis')
    string(name: 'REGISTRY', defaultValue: 'docker.io/nileshkatalkar', description: 'Registry/namespace for the image (e.g. docker.io/your-user, ghcr.io/your-org, or 127.0.0.1:5001)')
  }

  environment {
    REGISTRY      = "${params.REGISTRY ?: 'docker.io/nileshkatalkar'}"
    REGISTRY_HOST = "${(params.REGISTRY ?: 'docker.io/nileshkatalkar').split('/')[0]}"
    IMAGE_NAME    = 'jenkins-demo-app'
    SHORT_SHA     = "${env.GIT_COMMIT ? env.GIT_COMMIT.take(7) : 'local'}"
    IMAGE         = "${REGISTRY}/${IMAGE_NAME}:${SHORT_SHA}"
    K8S_NAMESPACE = 'default'
  }

  stages {
    stage('Checkout') {
      steps {
        checkout scm
        echo "Building commit ${SHORT_SHA} for ${params.TARGET_ENV}"
      }
    }

    stage('Unit Test') {
      steps {
        dir('app') {
          sh '''
            python3 -m venv .venv
            . .venv/bin/activate
            pip install --no-cache-dir -r requirements.txt
            python -m pytest -q
          '''
        }
      }
    }

    stage('Quality Gate (SonarQube)') {
      when { expression { return params.RUN_SONAR } }
      steps {
        dir('.') {
          withSonarQubeEnv('SonarQube-Lab') {
            sh 'sonar-scanner -Dproject.settings=config/sonar-project.properties'
          }
          timeout(time: 5, unit: 'MINUTES') {
            waitForQualityGate abortPipeline: true
          }
        }
      }
    }

    stage('Security Scan (Filesystem)') {
      steps {
        dir('.') {
          sh 'trivy fs --config config/trivy.yaml app/'
        }
      }
    }

    stage('Build Image') {
      steps {
        dir('app') {
          sh 'docker build -t "$IMAGE" .'
        }
      }
    }

    stage('Security Scan (Image)') {
      steps {
        dir('.') {
          sh 'trivy image --config config/trivy.yaml "$IMAGE"'
        }
      }
    }

    stage('Publish Image') {
      steps {
        withCredentials([usernamePassword(credentialsId: 'dockerhub-creds', usernameVariable: 'REG_USER', passwordVariable: 'REG_PASS')]) {
          sh '''
            echo "$REG_PASS" | docker login "$REGISTRY_HOST" -u "$REG_USER" --password-stdin
            ok=0
            for i in 1 2 3; do
              if docker push "$IMAGE"; then ok=1; break; fi
              echo "docker push attempt $i failed; retrying in 5s"
              sleep 5
            done
            test "$ok" = "1"
          '''
        }
      }
    }

    stage('Production Approval') {
      when {
        allOf {
          expression { return params.TARGET_ENV == 'production' }
          branch 'main'
        }
      }
      steps {
        input message: "Approve production deployment of ${IMAGE}?"
      }
    }

    stage('Deploy to Kubernetes') {
      steps {
        withCredentials([file(credentialsId: 'kubeconfig-lab', variable: 'KUBECONFIG')]) {
          sh '''
            kubectl set image deployment/jenkins-demo-app app="$IMAGE" -n "$K8S_NAMESPACE"
            kubectl rollout status deployment/jenkins-demo-app -n "$K8S_NAMESPACE" --timeout=120s
          '''
        }
      }
    }

    stage('Smoke Test') {
      steps {
        withCredentials([file(credentialsId: 'kubeconfig-lab', variable: 'KUBECONFIG')]) {
          script {
            smokeTest(namespace: env.K8S_NAMESPACE, serviceName: 'jenkins-demo-app')
          }
        }
      }
    }
  }

  post {
    success {
      echo "SUCCESS: ${IMAGE} deployed cleanly to ${params.TARGET_ENV}."
    }
    failure {
      echo "FAILED: Stage failure for ${IMAGE}. Check console output and kubectl events."
    }
    always {
      sh 'docker logout "$REGISTRY_HOST" || true'
      cleanWs()
    }
  }
}
