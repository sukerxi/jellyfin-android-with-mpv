import org.gradle.api.Project

/**
 * Get the version name from the current environment or use the fallback.
 * It will look for a environment variable called JELLYFIN_VERSION first.
 * Next it will look for a property called "jellyfin.version" and lastly it will use the fallback.
 * If the version in the environment starts with a "v" prefix it will be removed.
 *
 * Sample output:
 * v2.0.0 -> 2.0.0
 * null -> 0.0.0-dev.1 (unless different fallback set)
 */
fun Project.getVersionName(fallback: String = "0.0.0-dev.1") =
    getProperty("jellyfin.version")
        ?.removePrefix("v")
        ?: fallback

/**
 * Get the version code for a given semantic version.
 * Does not validate the input and thus will throw an exception when parts are missing.
 *
 * The pre-release part ("-rc.1", "-beta.1" etc.) defaults to 99. Only an explicit
 * numeric build segment after a dot (e.g. "rc.3" -> 3, within 0..99) is used;
 * commit hash suffixes such as "3.0.0-56677122" or "3.0.0-7c8a5cdd" are treated
 * as plain pre-release tags (99) so an all-digit short hash can never inflate
 * versionCode and block subsequent nightly installs as a downgrade.
 *
 * Layout (major 0..20, minor/patch/pre-release 0..99):
 *   MAJOR * 100000000 + MINOR * 1000000 + PATCH * 10000 + PRE_RELEASE
 *
 * The old scale (MAJOR * 1000000 + MINOR * 10000 + PATCH * 100 + PRE_RELEASE)
 * mapped numeric-only 8-digit commit hashes to values up to 102999999, so the
 * new base keeps every new code above those previously inflated codes while
 * still upgrading cleanly from older releases.
 *
 * Sample output:
 * 3.0.0-a28b22df -> 300000099
 * 3.0.0-56677122 -> 300000099
 * 0.0.0         ->     99
 * 1.1.1         -> 101010099
 * 0.7.0         ->   7000099
 * 2.0.0-rc.3    -> 200000003
 * 2.0.0         -> 200000099
 * 3.0.1         -> 300010099
 */
fun getVersionCode(versionName: String): Int {
    // Split to core and pre release parts with a default for pre release (null)
    val (versionCore, versionPreRelease) =
        when (val index = versionName.indexOf('-')) {
            // No pre-release part included
            -1 -> versionName to null
            // Pre-release part included
            else -> versionName.substring(0, index) to
                versionName.substring(index + 1, versionName.length)
        }

    // Parse core part
    val (major, minor, patch) = versionCore
        .splitToSequence('.')
        .mapNotNull(String::toIntOrNull)
        .take(3)
        .toList()

    // Parse pre release part: only "<type>.<number>" carries an explicit build number.
    // missingDelimiterValue must be empty: substringAfter('.') would otherwise return the
    // whole pre-release string and parse an all-digit commit hash as a huge number.
    val buildVersion = versionPreRelease
        ?.substringAfter('.', "")
        ?.let(String::toIntOrNull)
        ?.takeIf { it in 0..99 }

    // Build code
    var code = 0
    code += major * 100_000_000 // Major (0-20)
    code += minor * 1_000_000 // Minor (0-99)
    code += patch * 10_000 // Patch (0-99)
    code += buildVersion ?: 99 // Pre release (0-99)

    return code
}
