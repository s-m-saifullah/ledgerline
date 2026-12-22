import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { after, describe, test } from "node:test";

// Builds the off-site tool image from its real Dockerfile, the way the server does on first use
// (`docker build - < offsite.Dockerfile`), and asks the tools for their versions. A base image that moves
// to a newer Alpine can lose the pinned `age` (rclone 1.76.1 moved to Alpine 3.25, which has age 1.4 and no 1.3),
// and then every off-site upload fails on the server, a day after a release, with nothing in the pull request to
// say so. Skipped when Docker is not available (the CI runner has it).
const docker = (args, options = {}) =>
  spawnSync("docker", args, { encoding: "utf8", ...options });
const available = docker(["info"]).status === 0;
const dockerfile = readFileSync(
  new URL("../docker/offsite.Dockerfile", import.meta.url),
  "utf8",
);
const rclone = dockerfile.match(/^FROM rclone\/rclone:(\d+\.\d+\.\d+)$/m)?.[1];
const age = dockerfile.match(/age=~(\d+\.\d+)/)?.[1];
const image = "ledgerline-offsite-build-test";

describe("the off-site tool image", { skip: !available }, () => {
  after(() => {
    docker(["rmi", "-f", image]);
  });

  test("builds from its Dockerfile with the pinned rclone and age", () => {
    assert.ok(rclone && age, "offsite.Dockerfile has no rclone or age pin");
    const build = docker(["build", "-q", "-t", image, "-"], {
      input: dockerfile,
    });
    assert.equal(
      build.status,
      0,
      `the image does not build (an age pin the base image's Alpine no longer has?): ${build.stderr}`,
    );
    const ageVersion = docker(["run", "--rm", image, "age", "--version"]);
    assert.equal(ageVersion.status, 0, ageVersion.stderr);
    assert.match(
      ageVersion.stdout,
      new RegExp(`^v?${age.replace(".", "\\.")}\\.`),
    );
    const rcloneVersion = docker(["run", "--rm", image, "rclone", "version"]);
    assert.equal(rcloneVersion.status, 0, rcloneVersion.stderr);
    assert.match(
      rcloneVersion.stdout,
      new RegExp(`rclone v${rclone.replaceAll(".", "\\.")}`),
    );
  });
});
