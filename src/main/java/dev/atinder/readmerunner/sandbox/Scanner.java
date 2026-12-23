package dev.atinder.readmerunner.sandbox;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import dev.atinder.readmerunner.sandbox.Sandbox.Network;
import dev.atinder.readmerunner.sandbox.Sandbox.StageResult;

/**
 * Looks for dependencies with known problems (OSV-Scanner) and for passwords and keys left in the code (gitleaks). It
 * reports and never stops a run, because most repos have some, and the sandbox is what keeps us safe.
 */
class Scanner {

    record Finding(String tool, String severity, String description) {
    }

    static final String OSV_IMAGE = "ghcr.io/google/osv-scanner:v2.8.1";
    static final String GITLEAKS_IMAGE = "ghcr.io/gitleaks/gitleaks:v8.30.1";
    private static final int MAX_FINDINGS = 100;

    // The full reports are huge, so awk keeps one line per package or secret. The indentation tells the levels apart.
    private static final String OSV = """
            echo "$ osv-scanner scan source -r ."
            /osv-scanner scan source -r --no-resolve --format json . > /tmp/report.json 2> /tmp/error
            code=$?
            [ $code = 128 ] && { echo "No dependency list to check."; exit 0; }
            [ $code -gt 1 ] && { tail -n 2 /tmp/error; exit $code; }
            awk -F'"' '
              /^          "package": \\{/ { inside = 1; count = 0; worst = 0 }
              inside && /^            "name":/ { name = $4 }
              inside && /^            "version":/ { version = $4; inside = 0 }
              /^              "max_severity":/ { count++; if ($4 + 0 > worst) worst = $4 + 0 }
              /^          "vulnerabilities":/ { print "FOUND\\t" worst "\\t" name " " version "\\t" count }
            ' /tmp/report.json | sort -t "$(printf '\\t')" -k2,2nr
            """;

    private static final String GITLEAKS = """
            echo "$ gitleaks dir ."
            gitleaks dir . --redact --no-banner -l error -f json -r /tmp/report.json --exit-code 0 || exit 1
            awk -F'"' '
              /^  "RuleID":/ { rule = $4 }
              /^  "StartLine":/ { line = $3; gsub(/[^0-9]/, "", line) }
              /^  "File":/ { print "FOUND\\t" rule "\\t" $4 "\\t" line }
            ' /tmp/report.json
            """;

    private final Sandbox sandbox;
    private final String folder;
    private final RunLog logs;

    Scanner(Sandbox sandbox, String folder, RunLog logs) {
        this.sandbox = sandbox;
        this.folder = folder;
        this.logs = logs;
    }

    List<Finding> scan() {
        List<Finding> found = new ArrayList<>();
        for (String[] part : lines(OSV_IMAGE, Network.INSTALL, OSV)) {
            double score = Double.parseDouble(part[1]);
            found.add(new Finding("osv-scanner", severity(score), part[2] + " has " + part[3] + " known security problem"
                    + (part[3].equals("1") ? "" : "s") + (score > 0 ? ", the worst rated " + score + " out of 10" : "")));
        }
        int packages = found.size();
        for (String[] part : lines(GITLEAKS_IMAGE, Network.NONE, GITLEAKS)) {
            found.add(new Finding("gitleaks", "HIGH", "Possible " + part[1] + " left in " + part[2] + ", line " + part[3]));
        }
        found.stream().limit(20).forEach(f -> logs.add("scan", f.description()));
        logs.add("scan", "Dependencies with known problems: " + packages + ". Possible leaked secrets: "
                + (found.size() - packages) + ".");
        // Lists over the limit keep the worst dependencies, which come first, and always the secrets.
        while (found.size() > MAX_FINDINGS && packages > 0) {
            found.remove(--packages);
        }
        return found.subList(0, Math.min(found.size(), MAX_FINDINGS));
    }

    private List<String[]> lines(String image, Network network, String script) {
        List<String[]> found = new ArrayList<>();
        StageResult result = sandbox.stage(image, network, false, folder, Map.of(), script, line -> {
            String[] parts = line.split("\t");
            if (parts.length == 4 && parts[0].equals("FOUND")) {
                found.add(parts);
            } else {
                logs.add("scan", line);
            }
        });
        if (!result.ok()) {
            logs.add("scan", "This scan didn't finish, so problems may be missing.");
        }
        return found;
    }

    /** The usual CVSS bands. No score counts as medium, because we can't tell. */
    static String severity(double score) {
        return score >= 9 ? "CRITICAL" : score >= 7 ? "HIGH" : score >= 4 || score == 0 ? "MEDIUM" : "LOW";
    }
}
