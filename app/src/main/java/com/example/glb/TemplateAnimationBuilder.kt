package com.example.glb

import com.example.math.Quat
import com.example.math.Vec3
import kotlin.math.max

/**
 * Builds preloaded looping test animations (Caminata, Correr, Baile, Golpear, Patada, Salto)
 * tailored to each skeleton template so users can immediately verify skin weights and rig axes.
 */
object TemplateAnimationBuilder {

    fun buildAnimations(
        type: SkeletonTemplateType,
        doc: GlbDocument,
        baseJointIdx: Int,
        worldBox: BoundingBox
    ): List<GltfAnimation> = buildAnimationsForNodes(type, doc.nodes, baseJointIdx, worldBox)

    internal fun buildAnimationsForNodes(
        type: SkeletonTemplateType,
        nodes: List<GltfNode>,
        baseJointIdx: Int,
        worldBox: BoundingBox
    ): List<GltfAnimation> {
        return when (type) {
            SkeletonTemplateType.HUMANOID -> buildHumanoidAnimations(nodes, baseJointIdx, worldBox)
            SkeletonTemplateType.PLUSH_BEAR -> buildPlushBearAnimations(nodes, baseJointIdx, worldBox)
            SkeletonTemplateType.ARM -> buildArmAnimations(nodes, baseJointIdx, worldBox)
        }
    }

    private fun buildHumanoidAnimations(
        nodes: List<GltfNode>,
        base: Int,
        box: BoundingBox
    ): List<GltfAnimation> {
        // Offsets: 0=Pelvis, 1=Columna, 2=Torso, 3=Cuello, 4=Cabeza,
        // 5=Hombro_Izq, 6=Codo_Izq, 7=Mano_Izq,
        // 8=Hombro_Der, 9=Codo_Der, 10=Mano_Der,
        // 11=Cadera_Izq, 12=Rodilla_Izq, 13=Pie_Izq,
        // 14=Cadera_Der, 15=Rodilla_Der, 16=Pie_Der
        val h = max(box.size.y, 0.15f)
        val w = max(box.size.x, 0.15f)
        val pelvis = base + 0
        val columna = base + 1
        val torso = base + 2
        val cabeza = base + 4
        val shL = base + 5
        val elL = base + 6
        val shR = base + 8
        val elR = base + 9
        val hipL = base + 11
        val kneeL = base + 12
        val ankleL = base + 13
        val hipR = base + 14
        val kneeR = base + 15
        val ankleR = base + 16

        val walkT = floatArrayOf(0f, 0.15f, 0.30f, 0.45f, 0.60f, 0.75f, 0.90f, 1.05f, 1.20f)
        val walk = GltfAnimation(
            name = "Caminata",
            duration = 1.20f,
            channels = listOfNotNull(
                transOffsets(nodes, pelvis, walkT, listOf(
                    Vec3(0f, 0f, 0f), Vec3(0f, -0.015f * h, 0f), Vec3(0f, 0.025f * h, 0f),
                    Vec3(0f, -0.015f * h, 0f), Vec3(0f, 0f, 0f), Vec3(0f, -0.015f * h, 0f),
                    Vec3(0f, 0.025f * h, 0f), Vec3(0f, -0.015f * h, 0f), Vec3(0f, 0f, 0f)
                )),
                rotEuler(nodes, pelvis, walkT, listOf(
                    e(2f, 0f, 0f), e(3f, 6f, 2f), e(2f, 3f, 3f), e(3f, -5f, -1f),
                    e(2f, 0f, 0f), e(3f, -6f, -2f), e(2f, -3f, -3f), e(3f, 5f, 1f), e(2f, 0f, 0f)
                )),
                rotEuler(nodes, torso, walkT, listOf(
                    e(3f, 0f, 0f), e(4f, -8f, -2f), e(3f, -4f, -2f), e(4f, 6f, 1f),
                    e(3f, 0f, 0f), e(4f, 8f, 2f), e(3f, 4f, 2f), e(4f, -6f, -1f), e(3f, 0f, 0f)
                )),
                rotEuler(nodes, hipL, walkT, listOf(
                    e(0f, 0f, 0f), e(-32f, 0f, 0f), e(-14f, 0f, 0f), e(14f, 0f, 0f),
                    e(24f, 0f, 0f), e(12f, 0f, 0f), e(-18f, 0f, 0f), e(-26f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, kneeL, walkT, listOf(
                    e(10f, 0f, 0f), e(6f, 0f, 0f), e(14f, 0f, 0f), e(20f, 0f, 0f),
                    e(35f, 0f, 0f), e(52f, 0f, 0f), e(38f, 0f, 0f), e(12f, 0f, 0f), e(10f, 0f, 0f)
                )),
                rotEuler(nodes, ankleL, walkT, listOf(
                    e(0f, 0f, 0f), e(-10f, 0f, 0f), e(0f, 0f, 0f), e(12f, 0f, 0f),
                    e(18f, 0f, 0f), e(8f, 0f, 0f), e(-8f, 0f, 0f), e(-6f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, hipR, walkT, listOf(
                    e(0f, 0f, 0f), e(24f, 0f, 0f), e(12f, 0f, 0f), e(-18f, 0f, 0f),
                    e(-32f, 0f, 0f), e(-14f, 0f, 0f), e(14f, 0f, 0f), e(22f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, kneeR, walkT, listOf(
                    e(10f, 0f, 0f), e(35f, 0f, 0f), e(52f, 0f, 0f), e(38f, 0f, 0f),
                    e(6f, 0f, 0f), e(14f, 0f, 0f), e(20f, 0f, 0f), e(28f, 0f, 0f), e(10f, 0f, 0f)
                )),
                rotEuler(nodes, ankleR, walkT, listOf(
                    e(0f, 0f, 0f), e(18f, 0f, 0f), e(8f, 0f, 0f), e(-8f, 0f, 0f),
                    e(-10f, 0f, 0f), e(0f, 0f, 0f), e(12f, 0f, 0f), e(14f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, shL, walkT, listOf(
                    e(0f, 0f, 4f), e(24f, 0f, 4f), e(12f, 0f, 4f), e(-14f, 0f, 4f),
                    e(-28f, 0f, 4f), e(-12f, 0f, 4f), e(14f, 0f, 4f), e(20f, 0f, 4f), e(0f, 0f, 4f)
                )),
                rotEuler(nodes, elL, walkT, listOf(
                    e(-18f, 0f, 0f), e(-12f, 0f, 0f), e(-20f, 0f, 0f), e(-30f, 0f, 0f),
                    e(-38f, 0f, 0f), e(-26f, 0f, 0f), e(-16f, 0f, 0f), e(-14f, 0f, 0f), e(-18f, 0f, 0f)
                )),
                rotEuler(nodes, shR, walkT, listOf(
                    e(0f, 0f, -4f), e(-28f, 0f, -4f), e(-12f, 0f, -4f), e(14f, 0f, -4f),
                    e(24f, 0f, -4f), e(12f, 0f, -4f), e(-14f, 0f, -4f), e(-22f, 0f, -4f), e(0f, 0f, -4f)
                )),
                rotEuler(nodes, elR, walkT, listOf(
                    e(-18f, 0f, 0f), e(-38f, 0f, 0f), e(-26f, 0f, 0f), e(-16f, 0f, 0f),
                    e(-12f, 0f, 0f), e(-20f, 0f, 0f), e(-30f, 0f, 0f), e(-32f, 0f, 0f), e(-18f, 0f, 0f)
                ))
            )
        )

        val runT = floatArrayOf(0f, 0.09f, 0.18f, 0.27f, 0.36f, 0.45f, 0.54f, 0.63f, 0.72f)
        val run = GltfAnimation(
            name = "Correr",
            duration = 0.72f,
            channels = listOfNotNull(
                transOffsets(nodes, pelvis, runT, listOf(
                    Vec3(0f, 0.01f * h, 0f), Vec3(0f, -0.03f * h, 0f), Vec3(0f, 0.048f * h, 0f),
                    Vec3(0f, 0.02f * h, 0f), Vec3(0f, -0.03f * h, 0f), Vec3(0f, 0.048f * h, 0f),
                    Vec3(0f, 0.02f * h, 0f), Vec3(0f, -0.02f * h, 0f), Vec3(0f, 0.01f * h, 0f)
                )),
                rotEuler(nodes, pelvis, runT, listOf(
                    e(8f, 0f, 0f), e(10f, 10f, 3f), e(8f, 6f, 4f), e(10f, -6f, -2f),
                    e(10f, -10f, -3f), e(8f, -6f, -4f), e(10f, 6f, 2f), e(9f, 4f, 1f), e(8f, 0f, 0f)
                )),
                rotEuler(nodes, torso, runT, listOf(
                    e(12f, 0f, 0f), e(14f, -15f, -3f), e(12f, -8f, -3f), e(14f, 10f, 2f),
                    e(14f, 15f, 3f), e(12f, 8f, 3f), e(14f, -10f, -2f), e(13f, -6f, -1f), e(12f, 0f, 0f)
                )),
                rotEuler(nodes, cabeza, runT, listOf(
                    e(-12f, 0f, 0f), e(-14f, 5f, 0f), e(-12f, 2f, 0f), e(-14f, -4f, 0f),
                    e(-14f, -5f, 0f), e(-12f, -2f, 0f), e(-14f, 4f, 0f), e(-13f, 2f, 0f), e(-12f, 0f, 0f)
                )),
                rotEuler(nodes, hipL, runT, listOf(
                    e(-10f, 0f, 0f), e(-58f, 0f, 0f), e(-24f, 0f, 0f), e(22f, 0f, 0f),
                    e(44f, 0f, 0f), e(18f, 0f, 0f), e(-34f, 0f, 0f), e(-48f, 0f, 0f), e(-10f, 0f, 0f)
                )),
                rotEuler(nodes, kneeL, runT, listOf(
                    e(35f, 0f, 0f), e(22f, 0f, 0f), e(28f, 0f, 0f), e(52f, 0f, 0f),
                    e(88f, 0f, 0f), e(92f, 0f, 0f), e(65f, 0f, 0f), e(26f, 0f, 0f), e(35f, 0f, 0f)
                )),
                rotEuler(nodes, hipR, runT, listOf(
                    e(15f, 0f, 0f), e(44f, 0f, 0f), e(18f, 0f, 0f), e(-34f, 0f, 0f),
                    e(-58f, 0f, 0f), e(-24f, 0f, 0f), e(22f, 0f, 0f), e(36f, 0f, 0f), e(15f, 0f, 0f)
                )),
                rotEuler(nodes, kneeR, runT, listOf(
                    e(45f, 0f, 0f), e(88f, 0f, 0f), e(92f, 0f, 0f), e(65f, 0f, 0f),
                    e(22f, 0f, 0f), e(28f, 0f, 0f), e(52f, 0f, 0f), e(70f, 0f, 0f), e(45f, 0f, 0f)
                )),
                rotEuler(nodes, shL, runT, listOf(
                    e(10f, 0f, 8f), e(48f, 0f, 8f), e(24f, 0f, 8f), e(-28f, 0f, 8f),
                    e(-54f, 0f, 8f), e(-26f, 0f, 8f), e(22f, 0f, 8f), e(38f, 0f, 8f), e(10f, 0f, 8f)
                )),
                rotEuler(nodes, elL, runT, listOf(
                    e(-78f, 0f, 0f), e(-68f, 0f, 0f), e(-76f, 0f, 0f), e(-86f, 0f, 0f),
                    e(-92f, 0f, 0f), e(-82f, 0f, 0f), e(-72f, 0f, 0f), e(-70f, 0f, 0f), e(-78f, 0f, 0f)
                )),
                rotEuler(nodes, shR, runT, listOf(
                    e(-10f, 0f, -8f), e(-54f, 0f, -8f), e(-26f, 0f, -8f), e(22f, 0f, -8f),
                    e(48f, 0f, -8f), e(24f, 0f, -8f), e(-28f, 0f, -8f), e(-42f, 0f, -8f), e(-10f, 0f, -8f)
                )),
                rotEuler(nodes, elR, runT, listOf(
                    e(-78f, 0f, 0f), e(-92f, 0f, 0f), e(-82f, 0f, 0f), e(-72f, 0f, 0f),
                    e(-68f, 0f, 0f), e(-76f, 0f, 0f), e(-86f, 0f, 0f), e(-88f, 0f, 0f), e(-78f, 0f, 0f)
                ))
            )
        )

        val danceT = floatArrayOf(0f, 0.20f, 0.40f, 0.60f, 0.80f, 1.00f, 1.20f, 1.40f, 1.60f)
        val dance = GltfAnimation(
            name = "Baile",
            duration = 1.60f,
            channels = listOfNotNull(
                transOffsets(nodes, pelvis, danceT, listOf(
                    Vec3(0f, 0f, 0f), Vec3(0.055f * w, -0.04f * h, 0f), Vec3(0.03f * w, 0.015f * h, 0f),
                    Vec3(-0.055f * w, -0.04f * h, 0f), Vec3(0f, 0.01f * h, 0f), Vec3(0.055f * w, -0.04f * h, 0f),
                    Vec3(0.02f * w, 0.02f * h, 0f), Vec3(-0.055f * w, -0.04f * h, 0f), Vec3(0f, 0f, 0f)
                )),
                rotEuler(nodes, pelvis, danceT, listOf(
                    e(0f, 0f, 0f), e(4f, 12f, -8f), e(-2f, 6f, -4f), e(4f, -12f, 8f),
                    e(0f, 0f, 0f), e(4f, 14f, -9f), e(-2f, 5f, -3f), e(4f, -14f, 9f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, torso, danceT, listOf(
                    e(0f, 0f, 0f), e(-6f, -14f, 10f), e(6f, -6f, 5f), e(-6f, 14f, -10f),
                    e(4f, 0f, 0f), e(-8f, -16f, 12f), e(6f, -4f, 4f), e(-8f, 16f, -12f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, cabeza, danceT, listOf(
                    e(0f, 0f, 0f), e(12f, 8f, -8f), e(-6f, 4f, 4f), e(12f, -8f, 8f),
                    e(-4f, 0f, 0f), e(14f, 10f, -10f), e(-6f, 0f, 0f), e(14f, -10f, 10f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, shL, danceT, listOf(
                    e(-35f, 0f, 25f), e(-95f, 10f, 55f), e(-60f, 0f, 35f), e(-120f, -15f, 75f),
                    e(-50f, 0f, 30f), e(-115f, 12f, 70f), e(-55f, 0f, 35f), e(-80f, -10f, 50f), e(-35f, 0f, 25f)
                )),
                rotEuler(nodes, elL, danceT, listOf(
                    e(-55f, 0f, 0f), e(-85f, 0f, 0f), e(-35f, 0f, 0f), e(-75f, 0f, 0f),
                    e(-45f, 0f, 0f), e(-90f, 0f, 0f), e(-40f, 0f, 0f), e(-80f, 0f, 0f), e(-55f, 0f, 0f)
                )),
                rotEuler(nodes, shR, danceT, listOf(
                    e(-35f, 0f, -25f), e(-120f, 15f, -75f), e(-55f, 0f, -35f), e(-95f, -10f, -55f),
                    e(-50f, 0f, -30f), e(-80f, 10f, -50f), e(-60f, 0f, -35f), e(-115f, -12f, -70f), e(-35f, 0f, -25f)
                )),
                rotEuler(nodes, elR, danceT, listOf(
                    e(-55f, 0f, 0f), e(-75f, 0f, 0f), e(-40f, 0f, 0f), e(-85f, 0f, 0f),
                    e(-45f, 0f, 0f), e(-80f, 0f, 0f), e(-35f, 0f, 0f), e(-90f, 0f, 0f), e(-55f, 0f, 0f)
                )),
                rotEuler(nodes, hipL, danceT, listOf(
                    e(0f, 0f, 0f), e(-24f, 0f, 5f), e(-6f, 0f, 2f), e(-14f, 0f, -3f),
                    e(0f, 0f, 0f), e(-26f, 0f, 6f), e(-6f, 0f, 2f), e(-14f, 0f, -3f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, kneeL, danceT, listOf(
                    e(0f, 0f, 0f), e(42f, 0f, 0f), e(10f, 0f, 0f), e(26f, 0f, 0f),
                    e(0f, 0f, 0f), e(46f, 0f, 0f), e(10f, 0f, 0f), e(26f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, hipR, danceT, listOf(
                    e(0f, 0f, 0f), e(-14f, 0f, 3f), e(-6f, 0f, -2f), e(-24f, 0f, -5f),
                    e(0f, 0f, 0f), e(-14f, 0f, 3f), e(-6f, 0f, -2f), e(-26f, 0f, -6f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, kneeR, danceT, listOf(
                    e(0f, 0f, 0f), e(26f, 0f, 0f), e(10f, 0f, 0f), e(42f, 0f, 0f),
                    e(0f, 0f, 0f), e(26f, 0f, 0f), e(10f, 0f, 0f), e(46f, 0f, 0f), e(0f, 0f, 0f)
                ))
            )
        )

        val punchT = floatArrayOf(0f, 0.16f, 0.34f, 0.48f, 0.72f, 0.92f, 1.10f)
        val punch = GltfAnimation(
            name = "Golpear",
            duration = 1.10f,
            channels = listOfNotNull(
                transOffsets(nodes, pelvis, punchT, listOf(
                    Vec3(0f, 0f, 0f), Vec3(0f, -0.025f * h, 0f), Vec3(0f, -0.02f * h, 0.04f * w),
                    Vec3(0f, -0.025f * h, 0f), Vec3(0f, -0.02f * h, 0.04f * w),
                    Vec3(0f, -0.01f * h, 0f), Vec3(0f, 0f, 0f)
                )),
                rotEuler(nodes, columna, punchT, listOf(
                    e(0f, 0f, 0f), e(6f, -14f, 0f), e(12f, 24f, 0f),
                    e(6f, 0f, 0f), e(10f, -22f, 0f), e(4f, -6f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, torso, punchT, listOf(
                    e(0f, 0f, 0f), e(6f, -14f, 0f), e(10f, 24f, -5f),
                    e(6f, 0f, 0f), e(10f, -20f, 5f), e(4f, -4f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, cabeza, punchT, listOf(
                    e(0f, 0f, 0f), e(-4f, 18f, 0f), e(-8f, -26f, 0f),
                    e(-4f, 0f, 0f), e(-8f, 22f, 0f), e(-2f, 6f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, shR, punchT, listOf(
                    e(0f, 0f, 0f), e(-38f, -15f, -25f), e(-94f, 10f, -6f),
                    e(-58f, 0f, -16f), e(-48f, -8f, -20f), e(-24f, 0f, -10f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, elR, punchT, listOf(
                    e(0f, 0f, 0f), e(-92f, 0f, 0f), e(-4f, 0f, 0f),
                    e(-86f, 0f, 0f), e(-88f, 0f, 0f), e(-42f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, shL, punchT, listOf(
                    e(0f, 0f, 0f), e(-60f, 8f, 18f), e(-52f, 12f, 22f),
                    e(-58f, 0f, 16f), e(-94f, -10f, 6f), e(-35f, 0f, 10f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, elL, punchT, listOf(
                    e(0f, 0f, 0f), e(-86f, 0f, 0f), e(-92f, 0f, 0f),
                    e(-84f, 0f, 0f), e(-4f, 0f, 0f), e(-40f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, hipL, punchT, listOf(
                    e(0f, 0f, 0f), e(-18f, 0f, 4f), e(-14f, 0f, 4f),
                    e(-18f, 0f, 4f), e(-16f, 0f, 4f), e(-8f, 0f, 2f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, kneeL, punchT, listOf(
                    e(0f, 0f, 0f), e(32f, 0f, 0f), e(26f, 0f, 0f),
                    e(30f, 0f, 0f), e(28f, 0f, 0f), e(14f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, hipR, punchT, listOf(
                    e(0f, 0f, 0f), e(12f, 0f, -4f), e(16f, 0f, -4f),
                    e(10f, 0f, -4f), e(14f, 0f, -4f), e(6f, 0f, -2f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, kneeR, punchT, listOf(
                    e(0f, 0f, 0f), e(24f, 0f, 0f), e(18f, 0f, 0f),
                    e(24f, 0f, 0f), e(22f, 0f, 0f), e(12f, 0f, 0f), e(0f, 0f, 0f)
                ))
            )
        )

        val kickT = floatArrayOf(0f, 0.20f, 0.38f, 0.56f, 0.74f, 0.96f, 1.20f)
        val kick = GltfAnimation(
            name = "Patada",
            duration = 1.20f,
            channels = listOfNotNull(
                transOffsets(nodes, pelvis, kickT, listOf(
                    Vec3(0f, 0f, 0f), Vec3(-0.045f * w, -0.02f * h, 0f), Vec3(-0.06f * w, -0.015f * h, 0f),
                    Vec3(-0.06f * w, -0.01f * h, 0f), Vec3(-0.045f * w, -0.02f * h, 0f),
                    Vec3(-0.02f * w, -0.01f * h, 0f), Vec3(0f, 0f, 0f)
                )),
                rotEuler(nodes, pelvis, kickT, listOf(
                    e(0f, 0f, 0f), e(-4f, -10f, -6f), e(-10f, -18f, -10f),
                    e(-14f, -22f, -12f), e(-8f, -14f, -8f), e(-3f, -6f, -3f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, torso, kickT, listOf(
                    e(0f, 0f, 0f), e(4f, 10f, 4f), e(-6f, 16f, 6f),
                    e(-12f, 20f, 8f), e(-4f, 12f, 5f), e(0f, 4f, 2f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, hipL, kickT, listOf(
                    e(0f, 0f, 0f), e(-35f, 0f, 6f), e(-76f, 0f, 10f),
                    e(-92f, 0f, 12f), e(-70f, 0f, 8f), e(-24f, 0f, 4f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, kneeL, kickT, listOf(
                    e(0f, 0f, 0f), e(55f, 0f, 0f), e(78f, 0f, 0f),
                    e(0f, 0f, 0f), e(65f, 0f, 0f), e(22f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, ankleL, kickT, listOf(
                    e(0f, 0f, 0f), e(12f, 0f, 0f), e(18f, 0f, 0f),
                    e(24f, 0f, 0f), e(14f, 0f, 0f), e(6f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, hipR, kickT, listOf(
                    e(0f, 0f, 0f), e(-10f, 0f, -4f), e(-12f, 0f, -6f),
                    e(-12f, 0f, -6f), e(-10f, 0f, -4f), e(-4f, 0f, -2f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, kneeR, kickT, listOf(
                    e(0f, 0f, 0f), e(18f, 0f, 0f), e(20f, 0f, 0f),
                    e(20f, 0f, 0f), e(18f, 0f, 0f), e(8f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, shL, kickT, listOf(
                    e(0f, 0f, 0f), e(-40f, 0f, 20f), e(18f, 0f, 32f),
                    e(28f, 0f, 38f), e(-20f, 0f, 22f), e(-10f, 0f, 10f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, elL, kickT, listOf(
                    e(0f, 0f, 0f), e(-70f, 0f, 0f), e(-45f, 0f, 0f),
                    e(-35f, 0f, 0f), e(-65f, 0f, 0f), e(-30f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, shR, kickT, listOf(
                    e(0f, 0f, 0f), e(-55f, 0f, -18f), e(-68f, 0f, -24f),
                    e(-75f, 0f, -26f), e(-52f, 0f, -18f), e(-25f, 0f, -8f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, elR, kickT, listOf(
                    e(0f, 0f, 0f), e(-82f, 0f, 0f), e(-86f, 0f, 0f),
                    e(-86f, 0f, 0f), e(-75f, 0f, 0f), e(-35f, 0f, 0f), e(0f, 0f, 0f)
                ))
            )
        )

        val jumpT = floatArrayOf(0f, 0.20f, 0.34f, 0.54f, 0.74f, 0.88f, 1.00f, 1.10f)
        val jump = GltfAnimation(
            name = "Salto",
            duration = 1.10f,
            channels = listOfNotNull(
                transOffsets(nodes, pelvis, jumpT, listOf(
                    Vec3(0f, 0f, 0f), Vec3(0f, -0.09f * h, 0f), Vec3(0f, 0.04f * h, 0f),
                    Vec3(0f, 0.23f * h, 0f), Vec3(0f, 0.06f * h, 0f), Vec3(0f, -0.07f * h, 0f),
                    Vec3(0f, -0.02f * h, 0f), Vec3(0f, 0f, 0f)
                )),
                rotEuler(nodes, torso, jumpT, listOf(
                    e(0f, 0f, 0f), e(18f, 0f, 0f), e(-6f, 0f, 0f),
                    e(-10f, 0f, 0f), e(4f, 0f, 0f), e(14f, 0f, 0f), e(4f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, shL, jumpT, listOf(
                    e(0f, 0f, 0f), e(40f, 0f, 14f), e(-65f, 0f, 22f),
                    e(-135f, 0f, 30f), e(-80f, 0f, 32f), e(-25f, 0f, 24f), e(-10f, 0f, 10f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, elL, jumpT, listOf(
                    e(0f, 0f, 0f), e(-24f, 0f, 0f), e(-18f, 0f, 0f),
                    e(-22f, 0f, 0f), e(-30f, 0f, 0f), e(-42f, 0f, 0f), e(-18f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, shR, jumpT, listOf(
                    e(0f, 0f, 0f), e(40f, 0f, -14f), e(-65f, 0f, -22f),
                    e(-135f, 0f, -30f), e(-80f, 0f, -32f), e(-25f, 0f, -24f), e(-10f, 0f, -10f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, elR, jumpT, listOf(
                    e(0f, 0f, 0f), e(-24f, 0f, 0f), e(-18f, 0f, 0f),
                    e(-22f, 0f, 0f), e(-30f, 0f, 0f), e(-42f, 0f, 0f), e(-18f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, hipL, jumpT, listOf(
                    e(0f, 0f, 0f), e(-48f, 0f, 4f), e(8f, 0f, 0f),
                    e(-38f, 0f, 4f), e(-14f, 0f, 2f), e(-42f, 0f, 4f), e(-12f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, kneeL, jumpT, listOf(
                    e(0f, 0f, 0f), e(84f, 0f, 0f), e(4f, 0f, 0f),
                    e(62f, 0f, 0f), e(22f, 0f, 0f), e(72f, 0f, 0f), e(20f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, hipR, jumpT, listOf(
                    e(0f, 0f, 0f), e(-48f, 0f, -4f), e(8f, 0f, 0f),
                    e(-38f, 0f, -4f), e(-14f, 0f, -2f), e(-42f, 0f, -4f), e(-12f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, kneeR, jumpT, listOf(
                    e(0f, 0f, 0f), e(84f, 0f, 0f), e(4f, 0f, 0f),
                    e(62f, 0f, 0f), e(22f, 0f, 0f), e(72f, 0f, 0f), e(20f, 0f, 0f), e(0f, 0f, 0f)
                ))
            )
        )

        return listOf(walk, run, dance, punch, kick, jump)
    }

    private fun buildPlushBearAnimations(
        nodes: List<GltfNode>,
        base: Int,
        box: BoundingBox
    ): List<GltfAnimation> {
        // 0=Panza_Raiz, 1=Torso_Gordo, 2=Cabeza, 3=Hocico, 4=Oreja_Izq, 5=Oreja_Der,
        // 6=Hombro_Izq, 7=Zarpa_Izq, 8=Hombro_Der, 9=Zarpa_Der,
        // 10=Muslo_Izq, 11=Pata_Izq, 12=Muslo_Der, 13=Pata_Der
        val h = max(box.size.y, 0.15f)
        val w = max(box.size.x, 0.15f)
        val root = base + 0
        val torso = base + 1
        val head = base + 2
        val snout = base + 3
        val earL = base + 4
        val earR = base + 5
        val shL = base + 6
        val pawL = base + 7
        val shR = base + 8
        val pawR = base + 9
        val thL = base + 10
        val ftL = base + 11
        val thR = base + 12
        val ftR = base + 13

        val walkT = floatArrayOf(0f, 0.15f, 0.30f, 0.45f, 0.60f, 0.75f, 0.90f, 1.05f, 1.20f)
        val walk = GltfAnimation(
            name = "Caminata",
            duration = 1.20f,
            channels = listOfNotNull(
                transOffsets(nodes, root, walkT, listOf(
                    Vec3(0f, 0f, 0f), Vec3(0.02f * w, -0.015f * h, 0f), Vec3(0f, 0.028f * h, 0f),
                    Vec3(-0.02f * w, -0.015f * h, 0f), Vec3(0f, 0f, 0f), Vec3(-0.02f * w, -0.015f * h, 0f),
                    Vec3(0f, 0.028f * h, 0f), Vec3(0.02f * w, -0.015f * h, 0f), Vec3(0f, 0f, 0f)
                )),
                rotEuler(nodes, root, walkT, listOf(
                    e(0f, 0f, 0f), e(3f, 8f, -6f), e(2f, 4f, -3f), e(3f, -6f, 5f),
                    e(0f, 0f, 0f), e(3f, -8f, 6f), e(2f, -4f, 3f), e(3f, 6f, -5f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, torso, walkT, listOf(
                    e(2f, 0f, 0f), e(4f, -9f, 5f), e(2f, -4f, 2f), e(4f, 8f, -4f),
                    e(2f, 0f, 0f), e(4f, 9f, -5f), e(2f, 4f, -2f), e(4f, -8f, 4f), e(2f, 0f, 0f)
                )),
                rotEuler(nodes, head, walkT, listOf(
                    e(0f, 0f, 0f), e(5f, 4f, 3f), e(-4f, 0f, 0f), e(5f, -4f, -3f),
                    e(0f, 0f, 0f), e(5f, -4f, -3f), e(-4f, 0f, 0f), e(5f, 4f, 3f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, earL, walkT, listOf(
                    e(0f, 0f, 0f), e(10f, 0f, 8f), e(-8f, 0f, -4f), e(8f, 0f, 6f),
                    e(0f, 0f, 0f), e(10f, 0f, 8f), e(-8f, 0f, -4f), e(8f, 0f, 6f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, earR, walkT, listOf(
                    e(0f, 0f, 0f), e(10f, 0f, -8f), e(-8f, 0f, 4f), e(8f, 0f, -6f),
                    e(0f, 0f, 0f), e(10f, 0f, -8f), e(-8f, 0f, 4f), e(8f, 0f, -6f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, shL, walkT, listOf(
                    e(0f, 0f, 8f), e(26f, 0f, 10f), e(12f, 0f, 8f), e(-16f, 0f, 8f),
                    e(-30f, 0f, 10f), e(-14f, 0f, 8f), e(16f, 0f, 8f), e(22f, 0f, 8f), e(0f, 0f, 8f)
                )),
                rotEuler(nodes, shR, walkT, listOf(
                    e(0f, 0f, -8f), e(-30f, 0f, -10f), e(-14f, 0f, -8f), e(16f, 0f, -8f),
                    e(26f, 0f, -10f), e(12f, 0f, -8f), e(-16f, 0f, -8f), e(-22f, 0f, -8f), e(0f, 0f, -8f)
                )),
                rotEuler(nodes, thL, walkT, listOf(
                    e(0f, 0f, 0f), e(-34f, 0f, 4f), e(-12f, 0f, 2f), e(16f, 0f, 0f),
                    e(26f, 0f, 0f), e(12f, 0f, 0f), e(-20f, 0f, 2f), e(-28f, 0f, 4f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, ftL, walkT, listOf(
                    e(0f, 0f, 0f), e(-12f, 0f, 0f), e(0f, 0f, 0f), e(18f, 0f, 0f),
                    e(24f, 0f, 0f), e(14f, 0f, 0f), e(-8f, 0f, 0f), e(-6f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, thR, walkT, listOf(
                    e(0f, 0f, 0f), e(26f, 0f, 0f), e(12f, 0f, 0f), e(-20f, 0f, -2f),
                    e(-34f, 0f, -4f), e(-12f, 0f, -2f), e(16f, 0f, 0f), e(22f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, ftR, walkT, listOf(
                    e(0f, 0f, 0f), e(24f, 0f, 0f), e(14f, 0f, 0f), e(-8f, 0f, 0f),
                    e(-12f, 0f, 0f), e(0f, 0f, 0f), e(18f, 0f, 0f), e(16f, 0f, 0f), e(0f, 0f, 0f)
                ))
            )
        )

        val runT = floatArrayOf(0f, 0.09f, 0.18f, 0.27f, 0.36f, 0.45f, 0.54f, 0.63f, 0.72f)
        val run = GltfAnimation(
            name = "Correr",
            duration = 0.72f,
            channels = listOfNotNull(
                transOffsets(nodes, root, runT, listOf(
                    Vec3(0f, 0.01f * h, 0f), Vec3(0f, -0.03f * h, 0f), Vec3(0f, 0.055f * h, 0f),
                    Vec3(0f, 0.02f * h, 0f), Vec3(0f, -0.03f * h, 0f), Vec3(0f, 0.055f * h, 0f),
                    Vec3(0f, 0.02f * h, 0f), Vec3(0f, -0.02f * h, 0f), Vec3(0f, 0.01f * h, 0f)
                )),
                rotEuler(nodes, torso, runT, listOf(
                    e(12f, 0f, 0f), e(15f, -14f, 0f), e(10f, -6f, 0f), e(15f, 12f, 0f),
                    e(15f, 14f, 0f), e(10f, 6f, 0f), e(15f, -12f, 0f), e(12f, -6f, 0f), e(12f, 0f, 0f)
                )),
                rotEuler(nodes, earL, runT, listOf(
                    e(0f, 0f, 0f), e(22f, 0f, 14f), e(-14f, 0f, -8f), e(16f, 0f, 10f),
                    e(22f, 0f, 14f), e(-14f, 0f, -8f), e(16f, 0f, 10f), e(8f, 0f, 4f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, earR, runT, listOf(
                    e(0f, 0f, 0f), e(22f, 0f, -14f), e(-14f, 0f, 8f), e(16f, 0f, -10f),
                    e(22f, 0f, -14f), e(-14f, 0f, 8f), e(16f, 0f, -10f), e(8f, 0f, -4f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, shL, runT, listOf(
                    e(10f, 0f, 12f), e(46f, 0f, 14f), e(20f, 0f, 12f), e(-32f, 0f, 14f),
                    e(-56f, 0f, 16f), e(-24f, 0f, 12f), e(24f, 0f, 12f), e(36f, 0f, 12f), e(10f, 0f, 12f)
                )),
                rotEuler(nodes, pawL, runT, listOf(
                    e(-35f, 0f, 0f), e(-28f, 0f, 0f), e(-35f, 0f, 0f), e(-48f, 0f, 0f),
                    e(-55f, 0f, 0f), e(-42f, 0f, 0f), e(-32f, 0f, 0f), e(-30f, 0f, 0f), e(-35f, 0f, 0f)
                )),
                rotEuler(nodes, shR, runT, listOf(
                    e(-10f, 0f, -12f), e(-56f, 0f, -16f), e(-24f, 0f, -12f), e(24f, 0f, -12f),
                    e(46f, 0f, -14f), e(20f, 0f, -12f), e(-32f, 0f, -14f), e(-42f, 0f, -12f), e(-10f, 0f, -12f)
                )),
                rotEuler(nodes, pawR, runT, listOf(
                    e(-35f, 0f, 0f), e(-55f, 0f, 0f), e(-42f, 0f, 0f), e(-32f, 0f, 0f),
                    e(-28f, 0f, 0f), e(-35f, 0f, 0f), e(-48f, 0f, 0f), e(-46f, 0f, 0f), e(-35f, 0f, 0f)
                )),
                rotEuler(nodes, thL, runT, listOf(
                    e(-10f, 0f, 0f), e(-54f, 0f, 6f), e(-20f, 0f, 4f), e(22f, 0f, 0f),
                    e(42f, 0f, 0f), e(18f, 0f, 0f), e(-30f, 0f, 4f), e(-44f, 0f, 6f), e(-10f, 0f, 0f)
                )),
                rotEuler(nodes, thR, runT, listOf(
                    e(12f, 0f, 0f), e(42f, 0f, 0f), e(18f, 0f, 0f), e(-30f, 0f, -4f),
                    e(-54f, 0f, -6f), e(-20f, 0f, -4f), e(22f, 0f, 0f), e(34f, 0f, 0f), e(12f, 0f, 0f)
                ))
            )
        )

        val danceT = floatArrayOf(0f, 0.20f, 0.40f, 0.60f, 0.80f, 1.00f, 1.20f, 1.40f, 1.60f)
        val dance = GltfAnimation(
            name = "Baile",
            duration = 1.60f,
            channels = listOfNotNull(
                transOffsets(nodes, root, danceT, listOf(
                    Vec3(0f, 0f, 0f), Vec3(0.06f * w, -0.045f * h, 0f), Vec3(0.03f * w, 0.02f * h, 0f),
                    Vec3(-0.06f * w, -0.045f * h, 0f), Vec3(0f, 0.015f * h, 0f), Vec3(0.06f * w, -0.045f * h, 0f),
                    Vec3(0.02f * w, 0.02f * h, 0f), Vec3(-0.06f * w, -0.045f * h, 0f), Vec3(0f, 0f, 0f)
                )),
                rotEuler(nodes, root, danceT, listOf(
                    e(0f, 0f, 0f), e(4f, 14f, -10f), e(-4f, 6f, -4f), e(4f, -14f, 10f),
                    e(0f, 0f, 0f), e(4f, 16f, -10f), e(-4f, 6f, -4f), e(4f, -16f, 10f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, torso, danceT, listOf(
                    e(0f, 0f, 0f), e(-6f, -14f, 12f), e(6f, -4f, 4f), e(-6f, 14f, -12f),
                    e(4f, 0f, 0f), e(-8f, -16f, 14f), e(6f, -4f, 4f), e(-8f, 16f, -14f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, head, danceT, listOf(
                    e(0f, 0f, 0f), e(12f, 10f, -10f), e(-6f, 4f, 4f), e(12f, -10f, 10f),
                    e(-4f, 0f, 0f), e(14f, 12f, -12f), e(-6f, 0f, 0f), e(14f, -12f, 12f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, snout, danceT, listOf(
                    e(0f, 0f, 0f), e(-10f, 8f, 0f), e(8f, -6f, 0f), e(-10f, -8f, 0f),
                    e(6f, 0f, 0f), e(-12f, 8f, 0f), e(8f, 0f, 0f), e(-12f, -8f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, earL, danceT, listOf(
                    e(0f, 0f, 0f), e(-12f, 0f, 16f), e(10f, 0f, -8f), e(-12f, 0f, 16f),
                    e(6f, 0f, 0f), e(-14f, 0f, 18f), e(10f, 0f, -6f), e(-14f, 0f, 18f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, earR, danceT, listOf(
                    e(0f, 0f, 0f), e(-12f, 0f, -16f), e(10f, 0f, 8f), e(-12f, 0f, -16f),
                    e(6f, 0f, 0f), e(-14f, 0f, -18f), e(10f, 0f, 6f), e(-14f, 0f, -18f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, shL, danceT, listOf(
                    e(-35f, 0f, 25f), e(-110f, 10f, 65f), e(-55f, 0f, 35f), e(-125f, -12f, 80f),
                    e(-45f, 0f, 30f), e(-115f, 14f, 75f), e(-55f, 0f, 35f), e(-90f, -10f, 55f), e(-35f, 0f, 25f)
                )),
                rotEuler(nodes, shR, danceT, listOf(
                    e(-35f, 0f, -25f), e(-125f, 12f, -80f), e(-55f, 0f, -35f), e(-110f, -10f, -65f),
                    e(-45f, 0f, -30f), e(-90f, 10f, -55f), e(-55f, 0f, -35f), e(-115f, -14f, -75f), e(-35f, 0f, -25f)
                )),
                rotEuler(nodes, thL, danceT, listOf(
                    e(0f, 0f, 0f), e(-28f, 0f, 8f), e(-6f, 0f, 2f), e(-16f, 0f, -4f),
                    e(0f, 0f, 0f), e(-30f, 0f, 10f), e(-6f, 0f, 2f), e(-16f, 0f, -4f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, thR, danceT, listOf(
                    e(0f, 0f, 0f), e(-16f, 0f, 4f), e(-6f, 0f, -2f), e(-28f, 0f, -8f),
                    e(0f, 0f, 0f), e(-16f, 0f, 4f), e(-6f, 0f, -2f), e(-30f, 0f, -10f), e(0f, 0f, 0f)
                ))
            )
        )

        val punchT = floatArrayOf(0f, 0.16f, 0.34f, 0.48f, 0.72f, 0.92f, 1.10f)
        val punch = GltfAnimation(
            name = "Golpear",
            duration = 1.10f,
            channels = listOfNotNull(
                transOffsets(nodes, root, punchT, listOf(
                    Vec3(0f, 0f, 0f), Vec3(0f, -0.025f * h, 0f), Vec3(0f, -0.02f * h, 0.04f * w),
                    Vec3(0f, -0.025f * h, 0f), Vec3(0f, -0.02f * h, 0.04f * w),
                    Vec3(0f, -0.01f * h, 0f), Vec3(0f, 0f, 0f)
                )),
                rotEuler(nodes, torso, punchT, listOf(
                    e(0f, 0f, 0f), e(8f, -18f, 0f), e(12f, 28f, -6f),
                    e(6f, 0f, 0f), e(12f, -26f, 6f), e(4f, -6f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, head, punchT, listOf(
                    e(0f, 0f, 0f), e(-4f, 18f, 0f), e(-6f, -24f, 0f),
                    e(-4f, 0f, 0f), e(-6f, 22f, 0f), e(-2f, 6f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, shR, punchT, listOf(
                    e(0f, 0f, 0f), e(-36f, -18f, -26f), e(-92f, 18f, -8f),
                    e(-56f, 0f, -18f), e(-45f, -10f, -22f), e(-22f, 0f, -10f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, pawR, punchT, listOf(
                    e(0f, 0f, 0f), e(-50f, 0f, 0f), e(-8f, 0f, 0f),
                    e(-45f, 0f, 0f), e(-45f, 0f, 0f), e(-20f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, shL, punchT, listOf(
                    e(0f, 0f, 0f), e(-56f, 10f, 20f), e(-48f, 12f, 24f),
                    e(-56f, 0f, 18f), e(-92f, -18f, 8f), e(-25f, 0f, 10f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, pawL, punchT, listOf(
                    e(0f, 0f, 0f), e(-45f, 0f, 0f), e(-50f, 0f, 0f),
                    e(-45f, 0f, 0f), e(-8f, 0f, 0f), e(-20f, 0f, 0f), e(0f, 0f, 0f)
                ))
            )
        )

        val kickT = floatArrayOf(0f, 0.20f, 0.38f, 0.56f, 0.74f, 0.96f, 1.20f)
        val kick = GltfAnimation(
            name = "Patada",
            duration = 1.20f,
            channels = listOfNotNull(
                transOffsets(nodes, root, kickT, listOf(
                    Vec3(0f, 0f, 0f), Vec3(-0.055f * w, -0.02f * h, 0f), Vec3(-0.07f * w, -0.01f * h, 0f),
                    Vec3(-0.07f * w, 0f, 0f), Vec3(-0.055f * w, -0.02f * h, 0f),
                    Vec3(-0.025f * w, -0.01f * h, 0f), Vec3(0f, 0f, 0f)
                )),
                rotEuler(nodes, root, kickT, listOf(
                    e(0f, 0f, 0f), e(-4f, -10f, -8f), e(-10f, -16f, -12f),
                    e(-14f, -20f, -14f), e(-8f, -12f, -10f), e(-3f, -5f, -4f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, torso, kickT, listOf(
                    e(0f, 0f, 0f), e(4f, 10f, 6f), e(-6f, 16f, 8f),
                    e(-10f, 18f, 10f), e(-4f, 12f, 6f), e(0f, 4f, 2f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, thL, kickT, listOf(
                    e(0f, 0f, 0f), e(-40f, 0f, 10f), e(-76f, 0f, 14f),
                    e(-92f, 0f, 16f), e(-68f, 0f, 12f), e(-24f, 0f, 5f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, ftL, kickT, listOf(
                    e(0f, 0f, 0f), e(42f, 0f, 0f), e(56f, 0f, 0f),
                    e(-10f, 0f, 0f), e(46f, 0f, 0f), e(16f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, shL, kickT, listOf(
                    e(0f, 0f, 0f), e(-30f, 0f, 26f), e(20f, 0f, 38f),
                    e(28f, 0f, 44f), e(-16f, 0f, 26f), e(-8f, 0f, 12f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, shR, kickT, listOf(
                    e(0f, 0f, 0f), e(-52f, 0f, -24f), e(-64f, 0f, -32f),
                    e(-72f, 0f, -36f), e(-48f, 0f, -24f), e(-20f, 0f, -10f), e(0f, 0f, 0f)
                ))
            )
        )

        val jumpT = floatArrayOf(0f, 0.20f, 0.34f, 0.54f, 0.74f, 0.88f, 1.00f, 1.10f)
        val jump = GltfAnimation(
            name = "Salto",
            duration = 1.10f,
            channels = listOfNotNull(
                transOffsets(nodes, root, jumpT, listOf(
                    Vec3(0f, 0f, 0f), Vec3(0f, -0.09f * h, 0f), Vec3(0f, 0.04f * h, 0f),
                    Vec3(0f, 0.22f * h, 0f), Vec3(0f, 0.05f * h, 0f), Vec3(0f, -0.08f * h, 0f),
                    Vec3(0f, -0.02f * h, 0f), Vec3(0f, 0f, 0f)
                )),
                rotEuler(nodes, torso, jumpT, listOf(
                    e(0f, 0f, 0f), e(16f, 0f, 0f), e(-6f, 0f, 0f),
                    e(-12f, 0f, 0f), e(4f, 0f, 0f), e(14f, 0f, 0f), e(4f, 0f, 0f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, earL, jumpT, listOf(
                    e(0f, 0f, 0f), e(12f, 0f, 8f), e(-18f, 0f, -10f),
                    e(-26f, 0f, 18f), e(12f, 0f, 12f), e(18f, 0f, 12f), e(4f, 0f, 4f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, earR, jumpT, listOf(
                    e(0f, 0f, 0f), e(12f, 0f, -8f), e(-18f, 0f, 10f),
                    e(-26f, 0f, -18f), e(12f, 0f, -12f), e(18f, 0f, -12f), e(4f, 0f, -4f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, shL, jumpT, listOf(
                    e(0f, 0f, 0f), e(36f, 0f, 18f), e(-70f, 0f, 30f),
                    e(-130f, 0f, 42f), e(-75f, 0f, 38f), e(-22f, 0f, 26f), e(-8f, 0f, 12f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, shR, jumpT, listOf(
                    e(0f, 0f, 0f), e(36f, 0f, -18f), e(-70f, 0f, -30f),
                    e(-130f, 0f, -42f), e(-75f, 0f, -38f), e(-22f, 0f, -26f), e(-8f, 0f, -12f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, thL, jumpT, listOf(
                    e(0f, 0f, 0f), e(-42f, 0f, 8f), e(6f, 0f, 0f),
                    e(-36f, 0f, 10f), e(-12f, 0f, 4f), e(-38f, 0f, 8f), e(-10f, 0f, 2f), e(0f, 0f, 0f)
                )),
                rotEuler(nodes, thR, jumpT, listOf(
                    e(0f, 0f, 0f), e(-42f, 0f, -8f), e(6f, 0f, 0f),
                    e(-36f, 0f, -10f), e(-12f, 0f, -4f), e(-38f, 0f, -8f), e(-10f, 0f, -2f), e(0f, 0f, 0f)
                ))
            )
        )

        return listOf(walk, run, dance, punch, kick, jump)
    }

    private fun buildArmAnimations(
        nodes: List<GltfNode>,
        base: Int,
        box: BoundingBox
    ): List<GltfAnimation> {
        // 0=Base, 1=Hombro, 2=Brazo, 3=Codo, 4=Antebrazo, 5=Muneca, 6=Mano_Pinza
        val h = max(box.size.y, 0.15f)
        val b = base + 0
        val shoulder = base + 1
        val upper = base + 2
        val elbow = base + 3
        val forearm = base + 4
        val wrist = base + 5
        val gripper = base + 6

        val walkT = floatArrayOf(0f, 0.30f, 0.60f, 0.90f, 1.20f)
        val walk = GltfAnimation(
            name = "Caminata",
            duration = 1.20f,
            channels = listOfNotNull(
                rotEuler(nodes, shoulder, walkT, listOf(e(0f, 0f, 0f), e(12f, 24f, 0f), e(0f, 0f, 0f), e(-12f, -24f, 0f), e(0f, 0f, 0f))),
                rotEuler(nodes, upper, walkT, listOf(e(0f, 0f, 0f), e(-18f, 0f, 10f), e(0f, 0f, 0f), e(18f, 0f, -10f), e(0f, 0f, 0f))),
                rotEuler(nodes, elbow, walkT, listOf(e(0f, 0f, 0f), e(-32f, 0f, 0f), e(10f, 0f, 0f), e(-28f, 0f, 0f), e(0f, 0f, 0f))),
                rotEuler(nodes, wrist, walkT, listOf(e(0f, 0f, 0f), e(16f, 0f, 20f), e(0f, 0f, 0f), e(-16f, 0f, -20f), e(0f, 0f, 0f)))
            )
        )

        val runT = floatArrayOf(0f, 0.18f, 0.36f, 0.54f, 0.72f)
        val run = GltfAnimation(
            name = "Correr",
            duration = 0.72f,
            channels = listOfNotNull(
                rotEuler(nodes, b, runT, listOf(e(0f, 0f, 0f), e(0f, 22f, 0f), e(0f, 0f, 0f), e(0f, -22f, 0f), e(0f, 0f, 0f))),
                rotEuler(nodes, shoulder, runT, listOf(e(0f, 0f, 0f), e(-24f, 0f, 12f), e(0f, 0f, 0f), e(24f, 0f, -12f), e(0f, 0f, 0f))),
                rotEuler(nodes, elbow, runT, listOf(e(0f, 0f, 0f), e(42f, 0f, 0f), e(-10f, 0f, 0f), e(42f, 0f, 0f), e(0f, 0f, 0f))),
                rotEuler(nodes, gripper, runT, listOf(e(0f, 0f, 0f), e(-26f, 18f, 0f), e(14f, 0f, 0f), e(-26f, -18f, 0f), e(0f, 0f, 0f)))
            )
        )

        val danceT = floatArrayOf(0f, 0.40f, 0.80f, 1.20f, 1.60f)
        val dance = GltfAnimation(
            name = "Baile",
            duration = 1.60f,
            channels = listOfNotNull(
                rotEuler(nodes, b, danceT, listOf(e(0f, 0f, 0f), e(8f, 35f, 12f), e(-8f, 0f, -12f), e(8f, -35f, 10f), e(0f, 0f, 0f))),
                rotEuler(nodes, upper, danceT, listOf(e(0f, 0f, 0f), e(-22f, 0f, -20f), e(22f, 0f, 20f), e(-18f, 0f, -16f), e(0f, 0f, 0f))),
                rotEuler(nodes, elbow, danceT, listOf(e(0f, 0f, 0f), e(36f, 15f, 0f), e(-32f, -15f, 0f), e(30f, 10f, 0f), e(0f, 0f, 0f))),
                rotEuler(nodes, forearm, danceT, listOf(e(0f, 0f, 0f), e(0f, 0f, 28f), e(0f, 0f, -28f), e(0f, 0f, 24f), e(0f, 0f, 0f))),
                rotEuler(nodes, wrist, danceT, listOf(e(0f, 0f, 0f), e(-25f, 30f, 0f), e(25f, -30f, 0f), e(-20f, 20f, 0f), e(0f, 0f, 0f)))
            )
        )

        val punchT = floatArrayOf(0f, 0.22f, 0.46f, 0.74f, 1.10f)
        val punch = GltfAnimation(
            name = "Golpear",
            duration = 1.10f,
            channels = listOfNotNull(
                rotEuler(nodes, shoulder, punchT, listOf(e(0f, 0f, 0f), e(28f, 0f, 0f), e(-48f, 0f, 0f), e(-18f, 0f, 0f), e(0f, 0f, 0f))),
                rotEuler(nodes, elbow, punchT, listOf(e(0f, 0f, 0f), e(-65f, 0f, 0f), e(12f, 0f, 0f), e(-22f, 0f, 0f), e(0f, 0f, 0f))),
                rotEuler(nodes, wrist, punchT, listOf(e(0f, 0f, 0f), e(-20f, 0f, 0f), e(18f, 0f, 90f), e(10f, 0f, 30f), e(0f, 0f, 0f))),
                rotEuler(nodes, gripper, punchT, listOf(e(0f, 0f, 0f), e(-25f, 0f, 0f), e(28f, 0f, 0f), e(10f, 0f, 0f), e(0f, 0f, 0f)))
            )
        )

        val kickT = floatArrayOf(0f, 0.30f, 0.65f, 1.00f, 1.30f)
        val kick = GltfAnimation(
            name = "Patada",
            duration = 1.30f,
            channels = listOfNotNull(
                rotEuler(nodes, b, kickT, listOf(e(0f, 0f, 0f), e(0f, -55f, 0f), e(0f, 65f, 0f), e(0f, 20f, 0f), e(0f, 0f, 0f))),
                rotEuler(nodes, elbow, kickT, listOf(e(0f, 0f, 0f), e(-25f, 0f, 18f), e(35f, 0f, -22f), e(12f, 0f, -8f), e(0f, 0f, 0f))),
                rotEuler(nodes, forearm, kickT, listOf(e(0f, 0f, 0f), e(0f, 0f, -40f), e(0f, 0f, 45f), e(0f, 0f, 15f), e(0f, 0f, 0f))),
                rotEuler(nodes, gripper, kickT, listOf(e(0f, 0f, 0f), e(-20f, 0f, 0f), e(30f, 0f, 0f), e(10f, 0f, 0f), e(0f, 0f, 0f)))
            )
        )

        val jumpT = floatArrayOf(0f, 0.22f, 0.54f, 0.86f, 1.10f)
        val jump = GltfAnimation(
            name = "Salto",
            duration = 1.10f,
            channels = listOfNotNull(
                transOffsets(nodes, b, jumpT, listOf(
                    Vec3(0f, 0f, 0f), Vec3(0f, -0.06f * h, 0f), Vec3(0f, 0.18f * h, 0f),
                    Vec3(0f, -0.04f * h, 0f), Vec3(0f, 0f, 0f)
                )),
                rotEuler(nodes, shoulder, jumpT, listOf(e(0f, 0f, 0f), e(26f, 0f, 0f), e(-24f, 0f, 0f), e(16f, 0f, 0f), e(0f, 0f, 0f))),
                rotEuler(nodes, elbow, jumpT, listOf(e(0f, 0f, 0f), e(-48f, 0f, 0f), e(24f, 0f, 0f), e(-28f, 0f, 0f), e(0f, 0f, 0f))),
                rotEuler(nodes, gripper, jumpT, listOf(e(0f, 0f, 0f), e(-18f, 0f, 0f), e(26f, 0f, 0f), e(-12f, 0f, 0f), e(0f, 0f, 0f)))
            )
        )

        return listOf(walk, run, dance, punch, kick, jump)
    }

    private fun e(rx: Float, ry: Float, rz: Float) = Triple(rx, ry, rz)

    private fun rotEuler(
        nodes: List<GltfNode>,
        nodeIdx: Int,
        times: FloatArray,
        eulersDeg: List<Triple<Float, Float, Float>>
    ): AnimationChannelData? {
        if (nodeIdx !in nodes.indices || times.size != eulersDeg.size) return null
        val values = FloatArray(eulersDeg.size * 4)
        for (i in eulersDeg.indices) {
            val (rx, ry, rz) = eulersDeg[i]
            val q = Quat.fromEulerDeg(rx, ry, rz).normalized()
            val o = i * 4
            values[o] = q.x
            values[o + 1] = q.y
            values[o + 2] = q.z
            values[o + 3] = q.w
        }
        return AnimationChannelData(
            targetNode = nodeIdx,
            path = "rotation",
            times = times.copyOf(),
            values = values,
            interpolation = "LINEAR"
        )
    }

    private fun transOffsets(
        nodes: List<GltfNode>,
        nodeIdx: Int,
        times: FloatArray,
        offsets: List<Vec3>
    ): AnimationChannelData? {
        if (nodeIdx !in nodes.indices || times.size != offsets.size) return null
        val rest = nodes[nodeIdx].restTranslation
        val values = FloatArray(offsets.size * 3)
        for (i in offsets.indices) {
            val p = rest + offsets[i]
            val o = i * 3
            values[o] = p.x
            values[o + 1] = p.y
            values[o + 2] = p.z
        }
        return AnimationChannelData(
            targetNode = nodeIdx,
            path = "translation",
            times = times.copyOf(),
            values = values,
            interpolation = "LINEAR"
        )
    }
}
