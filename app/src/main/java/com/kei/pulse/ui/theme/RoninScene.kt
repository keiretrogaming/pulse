package com.kei.pulse.ui.theme

// GENERATED from the approved Ronin 2.0 board (RoninMain.dc.html, canvas v27) by conv_ronin.py — the
// scene's exact path geometry in board space (1280 × 720). Rendered by HudBackground.drawRoninScene.

internal object RoninScene {
    class S(
        val d: String,
        val fill: Long?,
        val fillAlpha: Float,
        val stroke: Long?,
        val strokeAlpha: Float,
        val strokeWidth: Float,
        /** Filled with the mist-wisp gradient (transparent at the left, ink to the right). */
        val wisp: Boolean,
        val tx: Float = 0f,
        val ty: Float = 0f,
        val scale: Float = 1f,
    )

    /** Mist wisps behind the far hills (drift ±40 px over 64 s). */
    val bandA = listOf(
        S("M760.0,514.1 C852.4,505.0 1045.6,506.0 1173.5,506.0 A6.5,6.5 0 0 1 1173.5,519.0 C1037.2,519.0 860.8,519.3 760.0,514.1 Z", fill = null, fillAlpha = 0.9f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = true, tx = 0f, ty = 0f, scale = 1.0f),
        S("M902.8,507.6 C991.0,506.4 1075.0,506.5 1173.5,506.5", fill = null, fillAlpha = 1.0f, stroke = 0xFFA7ACB4, strokeAlpha = 0.32f, strokeWidth = 1.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
        S("M950.0,540.3 C1020.4,535.4 1167.6,536.0 1266.5,536.0 A3.5,3.5 0 0 1 1266.5,543.0 C1161.2,543.0 1026.8,543.1 950.0,540.3 Z", fill = null, fillAlpha = 0.9f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = true, tx = 0f, ty = 0f, scale = 1.0f),
        S("M1058.8,536.8 C1126.0,536.4 1190.0,536.5 1266.5,536.5", fill = null, fillAlpha = 1.0f, stroke = 0xFFA7ACB4, strokeAlpha = 0.32f, strokeWidth = 1.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
        S("M690.0,475.0 C745.0,469.4 860.0,470.0 936.0,470.0 A4.0,4.0 0 0 1 936.0,478.0 C855.0,478.0 750.0,478.2 690.0,475.0 Z", fill = null, fillAlpha = 0.9f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = true, tx = 0f, ty = 0f, scale = 1.0f),
        S("M775.0,471.0 C827.5,470.4 877.5,470.5 936.0,470.5", fill = null, fillAlpha = 1.0f, stroke = 0xFFA7ACB4, strokeAlpha = 0.32f, strokeWidth = 1.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
    )

    /** The far hills. */
    val far = listOf(
        S("M0,642 C90,616 170,606 260,622 C350,638 420,604 520,612 C620,620 690,598 780,608 C850,616 880,640 940,652 L1066,650 C1120,636 1170,626 1220,634 C1250,638 1266,634 1280,636 L1280,720 L0,720 Z", fill = 0xFF17151A, fillAlpha = 0.97f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
    )

    /** Mist wisps in front of the far hills (drift ±20 px over 82 s). */
    val bandB = listOf(
        S("M640.0,605.0 C706.0,599.4 844.0,600.0 936.0,600.0 A4.0,4.0 0 0 1 936.0,608.0 C838.0,608.0 712.0,608.2 640.0,605.0 Z", fill = null, fillAlpha = 0.9f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = true, tx = 0f, ty = 0f, scale = 1.0f),
        S("M742.0,601.0 C805.0,600.4 865.0,600.5 936.0,600.5", fill = null, fillAlpha = 1.0f, stroke = 0xFFA7ACB4, strokeAlpha = 0.32f, strokeWidth = 1.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
        S("M860.0,578.0 C932.6,572.4 1084.4,573.0 1186.0,573.0 A4.0,4.0 0 0 1 1186.0,581.0 C1077.8,581.0 939.2,581.2 860.0,578.0 Z", fill = null, fillAlpha = 0.9f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = true, tx = 0f, ty = 0f, scale = 1.0f),
        S("M972.2,574.0 C1041.5,573.4 1107.5,573.5 1186.0,573.5", fill = null, fillAlpha = 1.0f, stroke = 0xFFA7ACB4, strokeAlpha = 0.32f, strokeWidth = 1.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
        S("M1092.0,596.3 C1133.8,591.4 1221.2,592.0 1278.5,592.0 A3.5,3.5 0 0 1 1278.5,599.0 C1217.4,599.0 1137.6,599.1 1092.0,596.3 Z", fill = null, fillAlpha = 0.9f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = true, tx = 0f, ty = 0f, scale = 1.0f),
        S("M1156.6,592.8 C1196.5,592.4 1234.5,592.5 1278.5,592.5", fill = null, fillAlpha = 1.0f, stroke = 0xFFA7ACB4, strokeAlpha = 0.32f, strokeWidth = 1.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
        S("M1064.0,633.6 C1116.8,627.3 1227.2,628.0 1299.5,628.0 A4.5,4.5 0 0 1 1299.5,637.0 C1222.4,637.0 1121.6,637.2 1064.0,633.6 Z", fill = null, fillAlpha = 0.9f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = true, tx = 0f, ty = 0f, scale = 1.0f),
        S("M1145.6,629.1 C1196.0,628.4 1244.0,628.5 1299.5,628.5", fill = null, fillAlpha = 1.0f, stroke = 0xFFA7ACB4, strokeAlpha = 0.32f, strokeWidth = 1.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
    )

    /** Near hills, the crag, the pine, the ronin and the foreground. */
    val near = listOf(
        S("M0,668 C110,650 200,646 300,660 C400,674 470,652 570,662 C660,671 740,672 830,684 L830,720 L0,720 Z", fill = 0xFF0F0E11, fillAlpha = 1.0f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
        S("M884,720 L912,684 L930,672 L944,662 L968,657 L1036,656 L1052,661 L1074,670 L1090,684 L1104,702 L1112,720 Z", fill = 0xFF08080A, fillAlpha = 1.0f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
        S("M930,686 L950,670 L972,664 M1040,664 L1062,676 L1074,694 M968,700 L996,688 L1028,692 L1046,706", fill = null, fillAlpha = 1.0f, stroke = 0xFF24262B, strokeAlpha = 1.0f, strokeWidth = 1.2f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
        S("M188.0,720.0 C196.0,686.0 208.0,654.0 234.0,632.0 C258.0,612.0 292.0,602.0 326.0,596.0 L328.0,603.0 C296.0,610.0 266.0,622.0 246.0,640.0 C222.0,662.0 212.0,690.0 210.0,720.0 Z", fill = 0xFF08080A, fillAlpha = 1.0f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
        S("M214.0,660.0 C194.0,648.0 170.0,644.0 148.0,646.0 L148.0,650.0 C170.0,650.0 192.0,654.0 212.0,666.0 Z", fill = 0xFF08080A, fillAlpha = 1.0f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
        S("M278.0,594.0 C278.0,579.6 293.4,573.8 308.7,575.8 C316.4,569.0 337.5,568.6 343.3,574.8 C358.6,572.4 374.0,579.6 374.0,594.0 Z", fill = 0xFF3A3D45, fillAlpha = 1.0f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
        S("M278.0,595.6 C278.0,581.2 293.4,575.4 308.7,577.4 C316.4,570.6 337.5,570.2 343.3,576.4 C358.6,574.0 374.0,581.2 374.0,595.6 Z", fill = 0xFF09090B, fillAlpha = 1.0f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
        S("M225.0,608.0 C225.0,596.0 236.2,591.2 247.4,592.8 C253.0,587.2 268.4,586.8 272.6,592.0 C283.8,590.0 295.0,596.0 295.0,608.0 Z", fill = 0xFF3A3D45, fillAlpha = 1.0f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
        S("M225.0,609.6 C225.0,597.6 236.2,592.8 247.4,594.4 C253.0,588.8 268.4,588.4 272.6,593.6 C283.8,591.6 295.0,597.6 295.0,609.6 Z", fill = 0xFF09090B, fillAlpha = 1.0f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
        S("M341.0,608.0 C341.0,598.4 350.3,594.6 359.6,595.8 C364.2,591.4 377.0,591.0 380.4,595.2 C389.7,593.6 399.0,598.4 399.0,608.0 Z", fill = 0xFF3A3D45, fillAlpha = 1.0f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
        S("M341.0,609.6 C341.0,600.0 350.3,596.2 359.6,597.4 C364.2,593.0 377.0,592.6 380.4,596.8 C389.7,595.2 399.0,600.0 399.0,609.6 Z", fill = 0xFF09090B, fillAlpha = 1.0f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
        S("M115.0,642.0 C115.0,631.2 125.6,626.9 136.1,628.3 C141.4,623.3 155.9,622.9 159.9,627.6 C170.4,625.8 181.0,631.2 181.0,642.0 Z", fill = 0xFF3A3D45, fillAlpha = 1.0f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
        S("M115.0,643.6 C115.0,632.8 125.6,628.5 136.1,629.9 C141.4,624.9 155.9,624.5 159.9,629.2 C170.4,627.4 181.0,632.8 181.0,643.6 Z", fill = 0xFF09090B, fillAlpha = 1.0f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
        S("M184.0,628.0 C184.0,619.6 191.7,616.2 199.4,617.4 C203.2,613.4 213.8,613.2 216.6,616.8 C224.3,615.4 232.0,619.6 232.0,628.0 Z", fill = 0xFF3A3D45, fillAlpha = 1.0f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
        S("M184.0,629.6 C184.0,621.2 191.7,617.8 199.4,619.0 C203.2,615.0 213.8,614.8 216.6,618.4 C224.3,617.0 232.0,621.2 232.0,629.6 Z", fill = 0xFF09090B, fillAlpha = 1.0f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
        S("M-31,-64 L-3,-83 L29,-64 C15,-60.5 -17,-60.5 -31,-64 Z M-7,-61 L7,-61 L6.5,-56 L-6.5,-56 Z M-15,-57 C-19,-49 -21,-39 -19.5,-28 L-23,-15 L-9,-16.5 L-7,-6 L-15.5,0 L-4,0 L1,-13 L6.5,0 L18.5,0 L10.5,-6.5 L11.5,-16.5 L24,-15 C31,-19 39,-21 46,-29 C38,-27.5 31,-27 26.5,-27 L22.5,-40 C20.5,-50 16.5,-55.5 12,-57.5 Z M5,-58.5 C18,-61 31,-56.5 47,-61.5 C35,-52.5 19,-52 5,-54.5 Z", fill = 0xFF050506, fillAlpha = 1.0f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = false, tx = 1004.0f, ty = 657.0f, scale = 1.14f),
        S("M-29,-43 L35,-25", fill = null, fillAlpha = 1.0f, stroke = 0xFF050506, strokeAlpha = 1.0f, strokeWidth = 2.8f, wisp = false, tx = 1004.0f, ty = 657.0f, scale = 1.14f),
        S("M-29,-43 L-13,-38.5", fill = null, fillAlpha = 1.0f, stroke = 0xFFC9D0D7, strokeAlpha = 0.35f, strokeWidth = 0.9f, wisp = false, tx = 1004.0f, ty = 657.0f, scale = 1.14f),
        S("M-10.46,-37.76 C-11.01,-35.85 -12.14,-34.50 -12.99,-34.74 C-13.84,-34.98 -14.09,-36.73 -13.54,-38.64 C-12.99,-40.55 -11.86,-41.90 -11.01,-41.66 C-10.16,-41.42 -9.91,-39.67 -10.46,-37.76 Z", fill = 0xFF050506, fillAlpha = 1.0f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = false, tx = 1004.0f, ty = 657.0f, scale = 1.14f),
        S("M0,700 C160,688 300,692 460,702 C600,710 720,706 860,712 L860,720 L0,720 Z", fill = 0xFF09090A, fillAlpha = 1.0f, stroke = null, strokeAlpha = 1.0f, strokeWidth = 0.0f, wisp = false, tx = 0f, ty = 0f, scale = 1.0f),
    )

    /** Falling maple leaves: x offset, scale, period (s), phase delay (s), colour, alpha, path. */
    class Leaf(val x: Float, val scale: Float, val period: Float, val delay: Float, val color: Long, val alpha: Float, val d: String)
    val leaves = listOf(
        Leaf(300.0f, 1.00f, 19.0f, 2.0f, 0xFFC8102E, 0.80f, "M0,-7 L1.8,-2.4 L6.4,-3.4 L3.4,0.6 L5.8,4.6 L1.2,3 L0,7.4 L-1.2,3 L-5.8,4.6 L-3.4,0.6 L-6.4,-3.4 L-1.8,-2.4 Z"),
        Leaf(560.0f, 0.80f, 23.0f, 9.0f, 0xFFE11D36, 0.70f, "M0,-7 L1.8,-2.4 L6.4,-3.4 L3.4,0.6 L5.8,4.6 L1.2,3 L0,7.4 L-1.2,3 L-5.8,4.6 L-3.4,0.6 L-6.4,-3.4 L-1.8,-2.4 Z"),
        Leaf(760.0f, 1.10f, 17.0f, 14.0f, 0xFFA30D24, 0.80f, "M0,-7 L1.8,-2.4 L6.4,-3.4 L3.4,0.6 L5.8,4.6 L1.2,3 L0,7.4 L-1.2,3 L-5.8,4.6 L-3.4,0.6 L-6.4,-3.4 L-1.8,-2.4 Z"),
        Leaf(1080.0f, 0.90f, 25.0f, 17.0f, 0xFFC8102E, 0.75f, "M0,-7 L1.8,-2.4 L6.4,-3.4 L3.4,0.6 L5.8,4.6 L1.2,3 L0,7.4 L-1.2,3 L-5.8,4.6 L-3.4,0.6 L-6.4,-3.4 L-1.8,-2.4 Z"),
        Leaf(1210.0f, 0.75f, 21.0f, 6.0f, 0xFFE11D36, 0.65f, "M0,-7 L1.8,-2.4 L6.4,-3.4 L3.4,0.6 L5.8,4.6 L1.2,3 L0,7.4 L-1.2,3 L-5.8,4.6 L-3.4,0.6 L-6.4,-3.4 L-1.8,-2.4 Z"),
    )
}
