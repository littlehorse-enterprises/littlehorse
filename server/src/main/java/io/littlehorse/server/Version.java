package io.littlehorse.server;

import io.littlehorse.sdk.common.proto.LittleHorseVersion;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Version {
    private static final LittleHorseVersion CURRENT_SERVER_VERSION = parseServerVersion();

    public static LittleHorseVersion getCurrentServerVersion() {
        return CURRENT_SERVER_VERSION;
    }

    private static LittleHorseVersion parseServerVersion() {
        Pattern pattern = Pattern.compile(
                "(?<major>0|[1-9]\\d*)\\.(?<minor>\\d+)(?:\\.(?<patch>\\d+))?(?:-(?<prerelease>[a-zA-Z0-9]+))?");
        Matcher matcher = pattern.matcher(ServerVersion.VERSION);
        if (matcher.matches()) {
            LittleHorseVersion.Builder builder = LittleHorseVersion.newBuilder()
                    .setMajorVersion(Integer.parseInt(matcher.group("major")))
                    .setMinorVersion(Integer.parseInt(matcher.group("minor")));

            if (matcher.group("patch") != null) {
                builder.setPatchVersion(Integer.parseInt(matcher.group("patch")));
            }

            if (matcher.group("prerelease") != null) {
                builder.setPreReleaseIdentifier(matcher.group("prerelease"));
            }

            return builder.build();
        }
        return null;
    }
}
