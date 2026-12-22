package com.harmonichq.ui.overview

import java.time.LocalDateTime

/**
 * Fourteen real days of Connor's as the engine answered them, for the picture of Overview's top the docs
 * site shows (site/), by his say-so of 2026-12-22 (docs/HARMONIC.md): the outcomes and the glucose
 * profile. The dates are made up, and the cards further down are [MadeOverview]'s.
 */
fun realFourteenDays(): OverviewAnswer {
    val end = LocalDateTime.of(2025, 5, 25, 23, 55)
    return MadeOverview.answer(Window.Days14).copy(
        outcomes = Outcomes(
            14, end.minusDays(14), end, Metrics(82.6, 1.4, 0.2, 16.0, 4.0, 146.9, 6.8, 32.8, nReadings = 3857),
            Previous(14, end.minusDays(28), end.minusDays(14), Metrics(82.8, 1.3, 0.1, 15.9, 4.2, 144.1, 6.8, 32.5, nReadings = 3963)),
        ),
        timeOfDay = TimeOfDay(
            70, 180,
            Pooled(
                15,
                listOf(
        ProfileBin(0, 140.0, 93.2, 109.0, 189.5, 323.8, true), ProfileBin(15, 131.0, 94.4, 113.0, 182.0, 245.0, true),
        ProfileBin(30, 131.0, 94.7, 111.0, 172.25, 215.3, true), ProfileBin(45, 129.0, 87.0, 109.0, 168.75, 203.2, true),
        ProfileBin(60, 128.0, 83.0, 105.5, 163.0, 192.0, true), ProfileBin(75, 127.0, 80.0, 100.0, 157.5, 182.0, true),
        ProfileBin(90, 123.5, 78.0, 94.25, 152.75, 172.3, true), ProfileBin(105, 122.0, 77.8, 92.0, 152.0, 175.2, true),
        ProfileBin(120, 118.5, 75.7, 88.25, 151.0, 177.0, true), ProfileBin(135, 116.0, 73.4, 90.0, 150.0, 180.6, true),
        ProfileBin(150, 121.0, 76.2, 91.0, 147.75, 180.0, true), ProfileBin(165, 124.0, 79.0, 92.0, 149.5, 179.0, true),
        ProfileBin(180, 127.0, 79.0, 95.0, 151.0, 179.0, true), ProfileBin(195, 127.0, 81.0, 96.75, 152.5, 179.0, true),
        ProfileBin(210, 127.0, 85.1, 100.75, 153.25, 177.0, true), ProfileBin(225, 127.0, 87.0, 102.75, 152.0, 174.9, true),
        ProfileBin(240, 129.0, 89.0, 103.0, 152.0, 172.2, true), ProfileBin(255, 129.0, 91.7, 107.0, 147.25, 178.6, true),
        ProfileBin(270, 129.5, 94.7, 110.75, 147.25, 194.6, true), ProfileBin(285, 130.0, 99.2, 115.0, 148.5, 198.0, true),
        ProfileBin(300, 130.0, 101.0, 122.0, 148.0, 205.0, true), ProfileBin(315, 132.0, 102.0, 123.0, 147.0, 217.6, true),
        ProfileBin(330, 134.0, 104.0, 123.0, 146.5, 220.0, true), ProfileBin(345, 135.0, 107.0, 121.25, 145.0, 220.0, true),
        ProfileBin(360, 135.0, 107.0, 121.0, 145.0, 220.0, true), ProfileBin(375, 135.0, 107.0, 119.0, 144.5, 250.0, true),
        ProfileBin(390, 136.0, 107.0, 119.0, 145.0, 254.0, true), ProfileBin(405, 138.0, 107.0, 119.0, 146.5, 254.0, true),
        ProfileBin(420, 138.5, 107.0, 119.0, 148.0, 253.9, true), ProfileBin(435, 139.0, 107.0, 121.0, 149.0, 251.8, true),
        ProfileBin(450, 139.0, 109.0, 122.75, 150.25, 231.9, true), ProfileBin(465, 139.0, 111.8, 122.0, 151.0, 212.0, true),
        ProfileBin(480, 137.5, 112.0, 122.0, 149.0, 196.0, true), ProfileBin(495, 135.0, 112.0, 119.0, 146.5, 176.8, true),
        ProfileBin(510, 132.0, 112.0, 118.0, 145.0, 174.0, true), ProfileBin(525, 130.0, 108.8, 117.0, 144.25, 173.0, true),
        ProfileBin(540, 129.0, 106.0, 116.0, 146.75, 172.3, true), ProfileBin(555, 129.0, 105.0, 113.0, 147.0, 173.0, true),
        ProfileBin(570, 129.0, 104.0, 112.0, 153.5, 172.0, true), ProfileBin(585, 129.0, 103.1, 111.0, 156.0, 174.7, true),
        ProfileBin(600, 128.5, 102.3, 110.0, 156.0, 179.7, true), ProfileBin(615, 130.0, 100.6, 110.0, 155.0, 186.4, true),
        ProfileBin(630, 129.0, 100.0, 110.0, 155.0, 192.0, true), ProfileBin(645, 129.0, 100.4, 111.0, 153.5, 190.6, true),
        ProfileBin(660, 129.0, 101.0, 113.0, 153.0, 185.2, true), ProfileBin(675, 132.5, 102.0, 116.0, 154.0, 175.7, true),
        ProfileBin(690, 135.0, 106.0, 117.0, 156.5, 167.0, true), ProfileBin(705, 137.0, 109.0, 118.5, 158.0, 166.0, true),
        ProfileBin(720, 140.0, 107.6, 120.0, 156.0, 166.2, true), ProfileBin(735, 144.0, 104.8, 120.0, 158.0, 167.6, true),
        ProfileBin(750, 143.0, 104.6, 119.75, 159.25, 173.4, true), ProfileBin(765, 141.0, 102.1, 113.0, 158.75, 174.9, true),
        ProfileBin(780, 139.0, 101.0, 113.0, 158.0, 176.0, true), ProfileBin(795, 139.0, 101.0, 118.0, 160.0, 178.4, true),
        ProfileBin(810, 141.0, 102.4, 121.0, 165.5, 181.8, true), ProfileBin(825, 144.0, 106.0, 129.0, 167.0, 182.2, true),
        ProfileBin(840, 153.0, 107.4, 133.0, 168.75, 183.0, true), ProfileBin(855, 155.0, 120.0, 137.0, 170.0, 183.0, true),
        ProfileBin(870, 156.0, 127.0, 142.75, 171.25, 185.4, true), ProfileBin(885, 157.0, 131.6, 143.0, 172.0, 184.8, true),
        ProfileBin(900, 157.0, 129.9, 143.0, 172.75, 184.0, true), ProfileBin(915, 157.0, 126.0, 140.0, 173.0, 185.0, true),
        ProfileBin(930, 157.0, 119.4, 135.0, 173.0, 184.0, true), ProfileBin(945, 155.0, 115.2, 131.0, 173.0, 184.0, true),
        ProfileBin(960, 154.0, 109.0, 126.0, 174.0, 184.8, true), ProfileBin(975, 151.0, 103.3, 118.25, 173.75, 186.7, true),
        ProfileBin(990, 147.0, 101.0, 110.0, 172.0, 187.6, true), ProfileBin(1005, 138.0, 98.0, 106.0, 168.0, 185.4, true),
        ProfileBin(1020, 134.0, 96.0, 104.0, 165.0, 182.6, true), ProfileBin(1035, 130.0, 96.0, 103.0, 162.0, 180.8, true),
        ProfileBin(1050, 128.0, 96.2, 103.0, 155.0, 171.6, true), ProfileBin(1065, 132.0, 97.0, 106.0, 150.0, 165.0, true),
        ProfileBin(1080, 135.0, 97.3, 114.0, 150.0, 165.7, true), ProfileBin(1095, 137.0, 102.0, 120.25, 154.0, 166.0, true),
        ProfileBin(1110, 139.0, 106.0, 123.0, 155.0, 167.0, true), ProfileBin(1125, 141.0, 110.0, 125.0, 155.75, 166.0, true),
        ProfileBin(1140, 142.5, 111.3, 127.25, 156.0, 167.0, true), ProfileBin(1155, 144.0, 111.0, 128.0, 157.0, 168.0, true),
        ProfileBin(1170, 145.0, 110.3, 128.0, 160.75, 171.7, true), ProfileBin(1185, 145.0, 99.0, 128.0, 163.0, 189.0, true),
        ProfileBin(1200, 146.0, 92.4, 127.0, 166.0, 207.2, true), ProfileBin(1215, 147.0, 92.4, 127.0, 176.0, 217.0, true),
        ProfileBin(1230, 150.0, 94.2, 128.0, 185.0, 226.6, true), ProfileBin(1245, 161.0, 95.2, 128.0, 189.0, 243.0, true),
        ProfileBin(1260, 163.0, 100.0, 131.0, 194.0, 244.0, true), ProfileBin(1275, 169.0, 103.6, 132.0, 211.0, 250.7, true),
        ProfileBin(1290, 173.0, 110.2, 132.0, 218.0, 260.6, true), ProfileBin(1305, 173.0, 114.0, 132.0, 224.0, 284.0, true),
        ProfileBin(1320, 170.0, 114.4, 133.0, 229.0, 294.2, true), ProfileBin(1335, 165.5, 114.0, 133.75, 233.5, 326.5, true),
        ProfileBin(1350, 163.0, 102.1, 132.0, 231.25, 332.9, true), ProfileBin(1365, 161.0, 91.3, 127.0, 228.0, 337.7, true),
        ProfileBin(1380, 154.0, 85.0, 120.0, 222.0, 340.4, true), ProfileBin(1395, 151.5, 85.0, 114.25, 218.25, 340.1, true),
        ProfileBin(1410, 149.5, 85.0, 109.75, 215.0, 331.5, true), ProfileBin(1425, 144.0, 87.0, 109.0, 201.5, 328.1, true),
                ),
            ),
        ),
    )
}
