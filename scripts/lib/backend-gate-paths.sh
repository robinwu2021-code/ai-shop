# 推送、验收记录复用和部署必须按同一组路径判定构建输入是否变化。
BACKEND_GATE_PATHS=(
  backend backend-modules pom.xml mvnw .mvn .github/workflows/backend.yml .githooks/pre-push
  scripts/check-head-compiles.sh scripts/check-beauty-module.sh scripts/backend-gate-cache.sh
  scripts/deploy-backend.sh scripts/lib/backend-gate-paths.sh scripts/tests/backend-module-gate.test.mjs
  scripts/check-business-modules.py scripts/tests/test_business_modules.py
  scripts/clean-module-env.py scripts/tests/test_module_release.py deploy/env-templates/shop-app.env.example
  scripts/verify-food-standalone-mysql.py scripts/lib/client_acceptance.py
  scripts/lib/module_mysql.py scripts/lib/BusinessModuleMigrations.java
)
