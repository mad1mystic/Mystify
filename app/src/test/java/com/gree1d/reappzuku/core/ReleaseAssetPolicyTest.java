package com.gree1d.reappzuku.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ReleaseAssetPolicyTest {
    @Test
    public void acceptsExactSignedWorkflowAsset() {
        assertTrue(ReleaseAssetPolicy.isTrustedApkAsset(
                "v1.2.3",
                "Mystify-v1.2.3.apk",
                "https://github.com/mad1mystic/Mystify/releases/download/v1.2.3/Mystify-v1.2.3.apk"));
        assertTrue(ReleaseAssetPolicy.isTrustedApkAsset(
                "1.2.3",
                "Mystify-1.2.3.apk",
                "https://github.com/mad1mystic/Mystify/releases/download/1.2.3/Mystify-1.2.3.apk"));
    }

    @Test
    public void constructsReleasePageOnlyFromTrustedProjectAndTag() {
        org.junit.Assert.assertEquals(
                "https://github.com/mad1mystic/Mystify/releases/tag/v1.2.3",
                ReleaseAssetPolicy.trustedReleasePageUrl("v1.2.3"));
        org.junit.Assert.assertEquals(
                "https://github.com/mad1mystic/Mystify/releases",
                ReleaseAssetPolicy.trustedReleasePageUrl("ondemand-test"));
        org.junit.Assert.assertEquals(
                "https://github.com/mad1mystic/Mystify/releases",
                ReleaseAssetPolicy.trustedReleasePageUrl(null));
    }

    @Test
    public void rejectsArbitraryApkFromSameRelease() {
        assertFalse(ReleaseAssetPolicy.isTrustedApkAsset(
                "v1.2.3",
                "other.apk",
                "https://github.com/mad1mystic/Mystify/releases/download/v1.2.3/other.apk"));
    }

    @Test
    public void rejectsExpectedNameFromWrongOriginOrRepository() {
        assertFalse(ReleaseAssetPolicy.isTrustedApkAsset(
                "v1.2.3",
                "Mystify-v1.2.3.apk",
                "https://example.com/Mystify-v1.2.3.apk"));
        assertFalse(ReleaseAssetPolicy.isTrustedApkAsset(
                "v1.2.3",
                "Mystify-v1.2.3.apk",
                "https://github.com/gree1d/Mystify/releases/download/v1.2.3/Mystify-v1.2.3.apk"));
    }

    @Test
    public void rejectsNonReleaseTagsAndWhitespaceVariants() {
        assertFalse(ReleaseAssetPolicy.isTrustedApkAsset(
                "ondemand-test",
                "Mystify-ondemand-test.apk",
                "https://github.com/mad1mystic/Mystify/releases/download/ondemand-test/Mystify-ondemand-test.apk"));
        assertFalse(ReleaseAssetPolicy.isTrustedApkAsset(
                " v1.2.3",
                "Mystify-v1.2.3.apk",
                "https://github.com/mad1mystic/Mystify/releases/download/v1.2.3/Mystify-v1.2.3.apk"));
    }
}
