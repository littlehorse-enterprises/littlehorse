# Running dependency security scans locally

LittleHorse publishes artifacts in several language ecosystems. JVM projects are
scanned with OWASP Dependency-Check and Sonatype OSS Index. The other SDKs and
tools are scanned with OSV-Scanner:

| Projects | Published to | Scan |
| --- | --- | --- |
| `server`, `sdk-java`, `test-utils`, `test-utils-container`, `canary` | Maven Central | [JVM projects](#jvm-projects) |
| `sdk-js`, `dashboard` | npm (`sdk-js`), Docker image (`dashboard`) | [Other SDKs and tools](#other-sdks-and-tools) |
| `sdk-python` | PyPI | [Other SDKs and tools](#other-sdks-and-tools) |
| `sdk-dotnet` | NuGet | [Other SDKs and tools](#other-sdks-and-tools) |
| `sdk-go`, `lhctl` | Go module proxy, GitHub releases | [Other SDKs and tools](#other-sdks-and-tools) |

Run all commands below from the repository root.

## JVM projects

LittleHorse uses the OWASP Dependency-Check Gradle plugin to scan JVM dependencies
for known vulnerabilities. The configuration lives in the root
[`build.gradle`](../../build.gradle).

### Prerequisites

- JDK 25, with `JAVA_HOME` pointing to the installation.
- Internet access to resolve dependencies and retrieve vulnerability data.
- A Sonatype Guide personal access token for OSS Index coverage.

Use the repository's `./gradlew` wrapper to run the scan.

### Configure Sonatype Guide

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

### Run the scan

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

### Read the report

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

### Coverage and troubleshooting

- The scan examines the current checkout's resolved dependencies. To assess a
  release, scan that release's dependency versions.
- JVM subprojects are selected through [`settings.gradle`](../../settings.gradle).
  Their eligible configurations include application, library, and build-tool
  dependencies. Test configurations are skipped by default; set
  `skipTestGroups.set(false)` in the root `dependencyCheck` block to include them.
- JavaScript and .NET analyzers are disabled in the root configuration, and Go
  and Python files are not scanned. Scan those projects with
  [OSV-Scanner](#other-sdks-and-tools).
- If OSS Index reports missing credentials, export the token again in the same
  terminal and rerun the aggregate command with `--rerun-tasks`.
- If Sonatype rejects requests, check token expiration and your Guide account's
  usage limits. Confirm the report was regenerated after a successful scan.

## Other SDKs and tools

The non-JVM SDKs and tools are scanned with
[OSV-Scanner](https://github.com/google/osv-scanner). It reads each project's
lockfile and checks the exact versions against [OSV.dev](https://osv.dev/), which
combines advisories from sources including the GitHub Advisory Database, the PyPA
advisory database, and the Go vulnerability database.

### Install OSV-Scanner

OSV-Scanner is a command-line tool. It does not need an account or API key.

On macOS, install it with Homebrew:

```bash
brew install osv-scanner
```

On Linux, download the prebuilt binary from the
[releases page](https://github.com/google/osv-scanner/releases) and put it on
your `PATH`. Use `osv-scanner_linux_arm64` on ARM machines:

```bash
curl -fsSL -o osv-scanner \
  https://github.com/google/osv-scanner/releases/latest/download/osv-scanner_linux_amd64
chmod +x osv-scanner
sudo mv osv-scanner /usr/local/bin/
```



Confirm the installation with `osv-scanner --version`. See the
[installation docs](https://google.github.io/osv-scanner/installation/) for
other package managers.

### Build the .NET dependency file

`sdk-dotnet` has no lockfile, so OSV-Scanner reads the `deps.json` file that the
build generates. It lists the SDK's direct and transitive NuGet packages. Build
with the .NET 10 SDK (see the [`sdk-dotnet` README](../../sdk-dotnet/README.md)):

```bash
dotnet build sdk-dotnet/LittleHorse.Sdk --configuration Release
```

Rebuild after changing the SDK's package references so the file stays current.
Skip this step and the `sdk-dotnet` lockfile line below to scan only the other
projects.

### Run the scan

```bash
osv-scanner scan source \
  -L sdk-js/pnpm-lock.yaml \
  -L dashboard/pnpm-lock.yaml \
  -L sdk-python/poetry.lock \
  -L sdk-dotnet/LittleHorse.Sdk/bin/Release/net10.0/LittleHorse.Sdk.deps.json \
  -L go.mod \
  -L lhctl/go.mod
```

| Lockfile | Project |
| --- | --- |
| `sdk-js/pnpm-lock.yaml` | `sdk-js` |
| `dashboard/pnpm-lock.yaml` | `dashboard` |
| `sdk-python/poetry.lock` | `sdk-python` |
| `sdk-dotnet/.../LittleHorse.Sdk.deps.json` | `sdk-dotnet` |
| `go.mod` (repository root) | `sdk-go` |
| `lhctl/go.mod` | `lhctl` |

Each `-L` names one lockfile, so you can drop lines to scan fewer projects. The
command exits with status `1` when it finds a vulnerability and `0` when it finds
none. Add `--format html --output osv-report.html` for a browsable report.

### Read the results

The summary line counts affected packages and vulnerabilities by severity. Each
table row lists:

- **OSV URL**: the advisory, with details and affected versions.
- **CVSS**: the severity score, when the advisory has one.
- **PACKAGE** and **VERSION**: the vulnerable package and the locked version.
- **FIXED VERSION**: the earliest version with a fix.
- **SOURCE**: the lockfile, which identifies the project.

OSV-Scanner reports every vulnerable version in a lockfile, including
development and test dependencies that are not shipped to users:

- Python packages from Poetry's development groups are marked `(dev)` in the
  **PACKAGE** column.
- Findings from `pnpm-lock.yaml` are not marked. Check whether a package reaches
  users with `pnpm why`, which labels each path as a production or dev
  dependency:

  ```bash
  pnpm --dir sdk-js why undici
  ```

- For Go modules, OSV-Scanner does not check whether the code calls the
  vulnerable function. Read the advisory to decide whether a finding applies.


