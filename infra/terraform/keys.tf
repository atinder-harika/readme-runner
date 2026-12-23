# Only placeholders. Put the real values in by hand, see README.md. Terraform never reads or stores them:
# value_wo is only sent when its version changes, and is not saved in the state.
resource "aws_ssm_parameter" "key" {
  for_each         = toset(["worker-token", "github-token", "gemini-api-key", "github-client-id", "github-client-secret"])
  name             = "/readme-runner/${each.key}"
  type             = "SecureString"
  tier             = "Standard" # free, unlike Advanced
  value_wo         = "not-set"
  value_wo_version = 1
}
