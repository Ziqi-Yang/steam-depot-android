package com.steamdepot.android.library

import `in`.dragonbra.javasteam.types.KeyValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PicsMetadataParserTest {
    @Test
    fun parsesBranchesDepotsAndCloudRoots() {
        val root =
            KeyValue("appinfo").apply {
                children.add(
                    KeyValue("common").apply {
                        children.add(KeyValue("name", "Mewgenics"))
                        children.add(KeyValue("type", "Game"))
                        children.add(KeyValue("developer", "Edmund McMillen"))
                    },
                )
                children.add(
                    KeyValue("depots").apply {
                        children.add(
                            KeyValue("branches").apply {
                                children.add(
                                    KeyValue("beta").apply {
                                        children.add(KeyValue("buildid", "20002"))
                                        children.add(KeyValue("timeupdated", "1796000500"))
                                        children.add(KeyValue("pwdrequired", "1"))
                                    },
                                )
                                children.add(
                                    KeyValue("public").apply {
                                        children.add(KeyValue("buildid", "20001"))
                                        children.add(KeyValue("timeupdated", "1796000000"))
                                    },
                                )
                            },
                        )
                        children.add(
                            KeyValue("686061").apply {
                                children.add(
                                    KeyValue("config").apply {
                                        children.add(KeyValue("oslist", "windows"))
                                        children.add(KeyValue("osarch", "64"))
                                    },
                                )
                                children.add(
                                    KeyValue("manifests").apply {
                                        children.add(
                                            KeyValue("public").apply {
                                                children.add(KeyValue("gid", "884422110099"))
                                                children.add(KeyValue("size", "1950000000"))
                                            },
                                        )
                                    },
                                )
                            },
                        )
                    },
                )
                children.add(
                    KeyValue("ufs").apply {
                        children.add(KeyValue("quota", "104857600"))
                        children.add(
                            KeyValue("savefiles").apply {
                                children.add(
                                    KeyValue("0").apply {
                                        children.add(KeyValue("root", "WinAppDataRoaming"))
                                        children.add(KeyValue("path", "Glaiel Games/Mewgenics"))
                                        children.add(KeyValue("pattern", "*.sav"))
                                    },
                                )
                            },
                        )
                    },
                )
            }

        val details = PicsMetadataParser.parseGameDetails(686060, root)
        assertEquals("Mewgenics", details.name)
        assertEquals("game", details.type)
        assertEquals(2, details.branches.size)
        assertEquals("public", details.branches[0].name)
        assertEquals("beta", details.branches[1].name)
        assertTrue(details.branches[1].passwordRequired)
        assertEquals(1, details.depots.size)
        assertTrue(details.depots[0].matchesOs("windows"))
        assertFalse(details.depots[0].matchesOs("macos"))
        assertEquals(884422110099L, details.depots[0].manifestForBranch("public"))
        assertEquals(1950000000L, details.depots[0].maxSizeBytes)
        assertTrue(details.hasCloudSaves)
        assertEquals("WinAppDataRoaming", details.cloudSaveRoots.first().root)
        assertEquals(listOf("windows"), details.availablePlatforms)
    }

    @Test
    fun derivesAvailablePlatformsAndSkipsSharedRedistributables() {
        val root =
            KeyValue("appinfo").apply {
                children.add(
                    KeyValue("common").apply {
                        children.add(KeyValue("name", "CrossPlatformGame"))
                        children.add(KeyValue("type", "Game"))
                        children.add(KeyValue("oslist", "windows,macos"))
                    },
                )
                children.add(
                    KeyValue("depots").apply {
                        // Shared VC Redist depot (should be ignored)
                        children.add(
                            KeyValue("228989").apply {
                                children.add(KeyValue("depotfromapp", "228980"))
                                children.add(KeyValue("sharedinstall", "1"))
                                children.add(
                                    KeyValue("config").apply {
                                        children.add(KeyValue("oslist", "windows"))
                                    },
                                )
                            },
                        )
                        // Windows depot
                        children.add(
                            KeyValue("1001").apply {
                                children.add(
                                    KeyValue("config").apply {
                                        children.add(KeyValue("oslist", "windows"))
                                    },
                                )
                                children.add(
                                    KeyValue("manifests").apply {
                                        children.add(
                                            KeyValue("public").apply {
                                                children.add(KeyValue("gid", "111"))
                                                children.add(KeyValue("size", "500000"))
                                            },
                                        )
                                    },
                                )
                            },
                        )
                        // Shared OS-agnostic data depot (matches every supported OS, should NOT invent Linux)
                        children.add(
                            KeyValue("1002").apply {
                                children.add(
                                    KeyValue("manifests").apply {
                                        children.add(
                                            KeyValue("public").apply {
                                                children.add(KeyValue("gid", "222"))
                                                children.add(KeyValue("size", "900000"))
                                            },
                                        )
                                    },
                                )
                            },
                        )
                    },
                )
            }

        val details = PicsMetadataParser.parseGameDetails(1000, root)
        assertEquals(listOf(1001, 1002), details.depots.map { it.depotId })
        assertEquals(listOf("windows", "macos"), details.availablePlatforms)
    }

    @Test
    fun windowsOnlyGameWithSharedContentDepotShowsOnlyWindows() {
        val details =
            GameDetails(
                appId = 686060,
                name = "Mewgenics",
                supportedOsList = listOf("windows"),
                depots =
                    listOf(
                        DepotInfo(depotId = 686061, name = "Windows", osList = listOf("windows")),
                        DepotInfo(depotId = 686062, name = "Shared Content", osList = emptyList()),
                    ),
            )
        assertEquals(listOf("windows"), details.availablePlatforms)
    }

    @Test
    fun parsesPackageAppIds() {
        val pkg =
            KeyValue("packageinfo").apply {
                children.add(
                    KeyValue("appids").apply {
                        children.add(KeyValue("0", "413150"))
                        children.add(KeyValue("1", "686060"))
                    },
                )
            }
        assertEquals(listOf(413150, 686060), PicsMetadataParser.parsePackageAppIds(pkg))
    }

    @Test
    fun usesBranchSpecificSizeInsteadOfHistoricalMaxSize() {
        val root =
            KeyValue("appinfo").apply {
                children.add(
                    KeyValue("common").apply {
                        children.add(KeyValue("name", "Hollow Knight"))
                        children.add(KeyValue("type", "Game"))
                    },
                )
                children.add(
                    KeyValue("depots").apply {
                        children.add(
                            KeyValue("367521").apply {
                                children.add(KeyValue("maxsize", "9569012393"))
                                children.add(
                                    KeyValue("config").apply {
                                        children.add(KeyValue("oslist", "windows"))
                                    },
                                )
                                children.add(
                                    KeyValue("manifests").apply {
                                        children.add(
                                            KeyValue("public").apply {
                                                children.add(KeyValue("gid", "1234567890"))
                                                children.add(KeyValue("size", "5231995691"))
                                                children.add(KeyValue("download", "1950000000"))
                                            },
                                        )
                                        children.add(
                                            KeyValue("1.4.3.2").apply {
                                                children.add(KeyValue("gid", "9876543210"))
                                                children.add(KeyValue("size", "9569012393"))
                                                children.add(KeyValue("download", "3400000000"))
                                            },
                                        )
                                    },
                                )
                            },
                        )
                    },
                )
            }

        val details = PicsMetadataParser.parseGameDetails(367520, root)
        val depot = details.depots.single()
        assertEquals(9569012393L, depot.maxSizeBytes)
        assertEquals(5231995691L, depot.sizeForBranch("public"))
        assertEquals(1950000000L, depot.downloadSizeForBranch("public"))
        assertEquals(9569012393L, depot.sizeForBranch("1.4.3.2"))
        assertEquals(3400000000L, depot.downloadSizeForBranch("1.4.3.2"))
        assertEquals(5231995691L, depot.sizeForBranch("nonexistent"))
    }

    @Test
    fun parsesHashedLibraryAssetsFullAndHeaderImage() {
        val root =
            KeyValue("appinfo").apply {
                children.add(
                    KeyValue("common").apply {
                        children.add(KeyValue("name", "Probably Stolen"))
                        children.add(KeyValue("type", "Game"))
                        children.add(
                            KeyValue("header_image").apply {
                                children.add(
                                    KeyValue("english", "8e4007011f88fe325fc27b05f676420682c8c6fd/header_alt_assets_3.jpg"),
                                )
                            },
                        )
                        children.add(
                            KeyValue("library_assets_full").apply {
                                children.add(
                                    KeyValue("library_capsule").apply {
                                        children.add(
                                            KeyValue("image").apply {
                                                children.add(
                                                    KeyValue("english", "5cb0a6457762778c2c3bcaaa06768bb77cc791a8/library_capsule.jpg"),
                                                )
                                            },
                                        )
                                    },
                                )
                                children.add(
                                    KeyValue("library_hero").apply {
                                        children.add(
                                            KeyValue("image").apply {
                                                children.add(
                                                    KeyValue("english", "5c4503e62e9ff9d138d93d972ebd1fe62af114bc/library_hero.jpg"),
                                                )
                                            },
                                        )
                                    },
                                )
                            },
                        )
                    },
                )
            }

        val details = PicsMetadataParser.parseGameDetails(4348910, root)
        assertEquals(
            "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/4348910/" +
                "8e4007011f88fe325fc27b05f676420682c8c6fd/header_alt_assets_3.jpg",
            details.headerImageUrl,
        )
        assertEquals(
            "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/4348910/" +
                "5cb0a6457762778c2c3bcaaa06768bb77cc791a8/library_capsule.jpg",
            details.portraitCoverUrl,
        )
        assertEquals(
            "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/4348910/" +
                "5c4503e62e9ff9d138d93d972ebd1fe62af114bc/library_hero.jpg",
            details.heroBannerUrl,
        )
        val summary = details.toSummary()
        assertEquals(details.headerImageUrl, summary.headerImageUrl)
        assertEquals(details.portraitCoverUrl, summary.portraitCoverUrl)
        assertEquals(details.heroBannerUrl, summary.heroBannerUrl)
    }
}
