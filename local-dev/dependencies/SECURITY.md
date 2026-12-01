# Running dependency security scans locally

LittleHorse uses the OWASP Dependency-Check Gradle plugin to scan JVM dependencies
for known vulnerabilities. The configuration lives in the root
[`build.gradle`](../../build.gradle).

Run all commands below from the repository root.

## Prerequisites

- JDK 25, with `JAVA_HOME` pointing to the installation.
- Internet access to resolve dependencies and retrieve vulnerability data.
- A Sonatype Guide personal access token for OSS Index coverage.

Use the repository's `./gradlew` wrapper to run the scan.

## Configure Sonatype Guide

1. Sign in or create an account at [Sonatype Guide](https://guide.sonatype.com/).
2. Open the account menu in the upper-right corner and select **User Tokens**.
3. Select **Generate Token**, enter a name such as `littlehorse-dependency-check`,
   and choose an expiration.
4. Copy the token before closing the dialog; it is only displayed once.

See Sonatype's [token instructions](https://help.sonatype.com/en/manage-guide-user-tokens.html)
for details.

Export the token in the terminal where you will run Gradle. These commands hide
the token while you paste it; press Enter after pasting.

For zsh:

```zsh
read -rs 'SONATYPE_GUIDE_TOKEN?Sonatype Guide token: '
export SONATYPE_GUIDE_TOKEN
```

For bash:

```bash
read -rsp 'Sonatype Guide token: ' SONATYPE_GUIDE_TOKEN
export SONATYPE_GUIDE_TOKEN
```

The root build reads `SONATYPE_GUIDE_TOKEN` from the environment. Keep the token
out of committed files. Without it, the OSS Index analyzer skips its checks,
reducing vulnerability coverage.

## Run the scan

```bash
./gradlew dependencyCheckAggregate --rerun-tasks
```

The aggregate task scans dependencies across the Gradle subprojects and writes
one combined report. `--rerun-tasks` forces a fresh analysis, including after
changing credentials or analyzer settings.

The first run downloads vulnerability data and can take several minutes.
Subsequent runs reuse the local cache. To update the NVD cache separately:

```bash
./gradlew dependencyCheckUpdate --info
```

The build uses both the configured NVD mirror (`nvd.datafeedUrl`) and Sonatype
Guide. Sonatype Guide supplements NVD coverage. Removing `datafeedUrl` switches
NVD updates back to the default REST API. See the
[NVD feed documentation](https://dependency-check.github.io/DependencyCheck/data/mirrornvd.html)
and [OSS Index documentation](https://dependency-check.github.io/DependencyCheck/analyzers/oss-index-analyzer.html).

## Read the report

Open `build/reports/dependency-check/dependency-check-report.html` in a browser.
On macOS:

```bash
open build/reports/dependency-check/dependency-check-report.html
```

1. Select a dependency in **Summary** to view its vulnerabilities.
2. Check **Referenced In Project/Scope** or **Referenced In Projects/Scopes**.
   For example, `server:runtimeClasspath` identifies the server's runtime
   dependency graph; `server:spotbugs` identifies its SpotBugs tool dependencies.
3. Check **Included by** to identify the parent dependencies bringing it in.
4. Review the advisory's affected versions and conditions before choosing an
   update or deciding whether a finding applies.

Use Gradle to trace a dependency in a particular subproject and configuration:

```bash
./gradlew :server:dependencyInsight \
  --dependency commons-lang3 \
  --configuration runtimeClasspath
```

The current configuration can report **BUILD SUCCESSFUL** while vulnerabilities
are present. Review the HTML report even when Gradle exits successfully.

## Coverage and troubleshooting

- The scan examines the current checkout's resolved dependencies. To assess a
  release, scan that release's dependency versions.
- JVM subprojects are selected through [`settings.gradle`](../../settings.gradle).
  Their eligible configurations include application, library, and build-tool
  dependencies. Test configurations are skipped by default; set
  `skipTestGroups.set(false)` in the root `dependencyCheck` block to include them.
- JavaScript and .NET analyzers are disabled in the root configuration. Other
  language projects need their own dependency scans.
- If OSS Index reports missing credentials, export the token again in the same
  terminal and rerun the aggregate command with `--rerun-tasks`.
- If Sonatype rejects requests, check token expiration and your Guide account's
  usage limits. Confirm the report was regenerated after a successful scan.
