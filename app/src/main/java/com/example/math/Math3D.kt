package com.example.math

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

data class Vec3(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = Vec3(x * s, y * s, z * s)
    operator fun div(s: Float) = if (abs(s) > 1e-8f) Vec3(x / s, y / s, z / s) else ZERO
    operator fun unaryMinus() = Vec3(-x, -y, -z)

    fun dot(o: Vec3): Float = x * o.x + y * o.y + z * o.z
    fun cross(o: Vec3): Vec3 = Vec3(
        y * o.z - z * o.y,
        z * o.x - x * o.z,
        x * o.y - y * o.x
    )

    fun lengthSquared(): Float = x * x + y * y + z * z
    fun length(): Float = sqrt(lengthSquared())
    fun normalized(): Vec3 {
        val len = length()
        return if (len > 1e-7f) this / len else Vec3(0f, 1f, 0f)
    }

    fun distanceTo(o: Vec3): Float = (this - o).length()
    fun lerp(o: Vec3, t: Float): Vec3 = Vec3(
        x + (o.x - x) * t,
        y + (o.y - y) * t,
        z + (o.z - z) * t
    )

    companion object {
        val ZERO = Vec3(0f, 0f, 0f)
        val ONE = Vec3(1f, 1f, 1f)
    }
}

/**
 * Quaternion stored in glTF order (x, y, z, w).
 */
data class Quat(
    val x: Float = 0f,
    val y: Float = 0f,
    val z: Float = 0f,
    val w: Float = 1f
) {
    fun normalized(): Quat {
        val len = sqrt(x * x + y * y + z * z + w * w)
        return if (len > 1e-7f) Quat(x / len, y / len, z / len, w / len) else IDENTITY
    }

    operator fun times(o: Quat): Quat = Quat(
        x = w * o.x + x * o.w + y * o.z - z * o.y,
        y = w * o.y - x * o.z + y * o.w + z * o.x,
        z = w * o.z + x * o.y - y * o.x + z * o.w,
        w = w * o.w - x * o.x - y * o.y - z * o.z
    ).normalized()

    fun conjugate(): Quat = Quat(-x, -y, -z, w)

    fun rotate(v: Vec3): Vec3 {
        val qv = Vec3(x, y, z)
        val uv = qv.cross(v)
        val uuv = qv.cross(uv)
        return v + ((uv * w) + uuv) * 2f
    }

    /**
     * Converts quaternion to Euler angles (pitch X, yaw Y, roll Z) in degrees
     * using extrinsic XYZ / intrinsic ZYX convention matching fromEulerDeg.
     */
    fun toEulerDeg(): Vec3 {
        val q = normalized()
        val sinrCosp = 2f * (q.w * q.x + q.y * q.z)
        val cosrCosp = 1f - 2f * (q.x * q.x + q.y * q.y)
        val rollX = atan2(sinrCosp, cosrCosp)

        val sinp = 2f * (q.w * q.y - q.z * q.x)
        val pitchY = if (abs(sinp) >= 1f) {
            if (sinp > 0f) (PI.toFloat() / 2f) else (-PI.toFloat() / 2f)
        } else {
            asin(sinp)
        }

        val sinyCosp = 2f * (q.w * q.z + q.x * q.y)
        val cosyCosp = 1f - 2f * (q.y * q.y + q.z * q.z)
        val yawZ = atan2(sinyCosp, cosyCosp)

        val rad2deg = 180f / PI.toFloat()
        return Vec3(rollX * rad2deg, pitchY * rad2deg, yawZ * rad2deg)
    }

    fun slerp(to: Quat, t: Float): Quat {
        var dot = x * to.x + y * to.y + z * to.z + w * to.w
        var b = to
        if (dot < 0f) {
            dot = -dot
            b = Quat(-to.x, -to.y, -to.z, -to.w)
        }
        if (dot > 0.9995f) {
            return Quat(
                x + t * (b.x - x),
                y + t * (b.y - y),
                z + t * (b.z - z),
                w + t * (b.w - w)
            ).normalized()
        }
        val theta0 = kotlin.math.acos(dot.coerceIn(-1f, 1f))
        val theta = theta0 * t
        val sinTheta = sin(theta)
        val sinTheta0 = sin(theta0)
        val s0 = cos(theta) - dot * sinTheta / sinTheta0
        val s1 = sinTheta / sinTheta0
        return Quat(
            s0 * x + s1 * b.x,
            s0 * y + s1 * b.y,
            s0 * z + s1 * b.z,
            s0 * w + s1 * b.w
        ).normalized()
    }

    companion object {
        val IDENTITY = Quat(0f, 0f, 0f, 1f)

        fun fromAxisAngle(axis: Vec3, angleDeg: Float): Quat {
            val n = axis.normalized()
            val half = angleDeg * (PI.toFloat() / 360f)
            val s = sin(half)
            return Quat(n.x * s, n.y * s, n.z * s, cos(half)).normalized()
        }

        /**
         * Creates quaternion from Euler angles (X, Y, Z) in degrees, matching toEulerDeg().
         */
        fun fromEulerDeg(rxDeg: Float, ryDeg: Float, rzDeg: Float): Quat {
            val deg2rad = PI.toFloat() / 180f
            val hx = rxDeg * deg2rad * 0.5f
            val hy = ryDeg * deg2rad * 0.5f
            val hz = rzDeg * deg2rad * 0.5f

            val cr = cos(hx); val sr = sin(hx)
            val cp = cos(hy); val sp = sin(hy)
            val cy = cos(hz); val sy = sin(hz)

            return Quat(
                x = sr * cp * cy - cr * sp * sy,
                y = cr * sp * cy + sr * cp * sy,
                z = cr * cp * sy - sr * sp * cy,
                w = cr * cp * cy + sr * sp * sy
            ).normalized()
        }

        fun fromRotationMatrix(
            m00: Float, m01: Float, m02: Float,
            m10: Float, m11: Float, m12: Float,
            m20: Float, m21: Float, m22: Float
        ): Quat {
            val trace = m00 + m11 + m22
            return if (trace > 0f) {
                val s = sqrt(trace + 1f) * 2f
                Quat(
                    x = (m21 - m12) / s,
                    y = (m02 - m20) / s,
                    z = (m10 - m01) / s,
                    w = 0.25f * s
                )
            } else if (m00 > m11 && m00 > m22) {
                val s = sqrt(max(1e-7f, 1f + m00 - m11 - m22)) * 2f
                Quat(
                    x = 0.25f * s,
                    y = (m01 + m10) / s,
                    z = (m02 + m20) / s,
                    w = (m21 - m12) / s
                )
            } else if (m11 > m22) {
                val s = sqrt(max(1e-7f, 1f + m11 - m00 - m22)) * 2f
                Quat(
                    x = (m01 + m10) / s,
                    y = 0.25f * s,
                    z = (m12 + m21) / s,
                    w = (m02 - m20) / s
                )
            } else {
                val s = sqrt(max(1e-7f, 1f + m22 - m00 - m11)) * 2f
                Quat(
                    x = (m02 + m20) / s,
                    y = (m12 + m21) / s,
                    z = 0.25f * s,
                    w = (m10 - m01) / s
                )
            }.normalized()
        }
    }
}

/**
 * Column-major 4x4 matrix matching glTF 2.0 and OpenGL ES conventions.
 */
class Mat4(val m: FloatArray = FloatArray(16).also {
    it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f
}) {
    init {
        require(m.size == 16)
    }

    operator fun times(o: Mat4): Mat4 {
        val out = FloatArray(16)
        val a = this.m
        val b = o.m
        for (col in 0..3) {
            val c4 = col * 4
            val b0 = b[c4]
            val b1 = b[c4 + 1]
            val b2 = b[c4 + 2]
            val b3 = b[c4 + 3]
            out[c4] = a[0] * b0 + a[4] * b1 + a[8] * b2 + a[12] * b3
            out[c4 + 1] = a[1] * b0 + a[5] * b1 + a[9] * b2 + a[13] * b3
            out[c4 + 2] = a[2] * b0 + a[6] * b1 + a[10] * b2 + a[14] * b3
            out[c4 + 3] = a[3] * b0 + a[7] * b1 + a[11] * b2 + a[15] * b3
        }
        return Mat4(out)
    }

    fun transformPoint(v: Vec3): Vec3 {
        val x = m[0] * v.x + m[4] * v.y + m[8] * v.z + m[12]
        val y = m[1] * v.x + m[5] * v.y + m[9] * v.z + m[13]
        val z = m[2] * v.x + m[6] * v.y + m[10] * v.z + m[14]
        val w = m[3] * v.x + m[7] * v.y + m[11] * v.z + m[15]
        return if (abs(w) > 1e-7f && abs(w - 1f) > 1e-6f) {
            Vec3(x / w, y / w, z / w)
        } else {
            Vec3(x, y, z)
        }
    }

    fun transformDirection(v: Vec3): Vec3 = Vec3(
        m[0] * v.x + m[4] * v.y + m[8] * v.z,
        m[1] * v.x + m[5] * v.y + m[9] * v.z,
        m[2] * v.x + m[6] * v.y + m[10] * v.z
    )

    fun extractTranslation(): Vec3 = Vec3(m[12], m[13], m[14])

    fun decomposeTRS(): Triple<Vec3, Quat, Vec3> {
        val t = Vec3(m[12], m[13], m[14])
        var sx = sqrt(m[0] * m[0] + m[1] * m[1] + m[2] * m[2])
        var sy = sqrt(m[4] * m[4] + m[5] * m[5] + m[6] * m[6])
        var sz = sqrt(m[8] * m[8] + m[9] * m[9] + m[10] * m[10])

        val det = m[0] * (m[5] * m[10] - m[9] * m[6]) -
            m[4] * (m[1] * m[10] - m[9] * m[2]) +
            m[8] * (m[1] * m[6] - m[5] * m[2])
        if (det < 0f) sx = -sx

        val invSx = if (abs(sx) > 1e-7f) 1f / sx else 0f
        val invSy = if (abs(sy) > 1e-7f) 1f / sy else 0f
        val invSz = if (abs(sz) > 1e-7f) 1f / sz else 0f

        val r = Quat.fromRotationMatrix(
            m[0] * invSx, m[4] * invSy, m[8] * invSz,
            m[1] * invSx, m[5] * invSy, m[9] * invSz,
            m[2] * invSx, m[6] * invSy, m[10] * invSz
        )
        return Triple(t, r, Vec3(sx, sy, sz))
    }

    fun inverted(): Mat4 {
        val inv = FloatArray(16)
        inv[0] = m[5] * m[10] * m[15] - m[5] * m[11] * m[14] - m[9] * m[6] * m[15] + m[9] * m[7] * m[14] + m[13] * m[6] * m[11] - m[13] * m[7] * m[10]
        inv[4] = -m[4] * m[10] * m[15] + m[4] * m[11] * m[14] + m[8] * m[6] * m[15] - m[8] * m[7] * m[14] - m[12] * m[6] * m[11] + m[12] * m[7] * m[10]
        inv[8] = m[4] * m[9] * m[15] - m[4] * m[11] * m[13] - m[8] * m[5] * m[15] + m[8] * m[7] * m[13] + m[12] * m[5] * m[11] - m[12] * m[7] * m[9]
        inv[12] = -m[4] * m[9] * m[14] + m[4] * m[10] * m[13] + m[8] * m[5] * m[14] - m[8] * m[6] * m[13] - m[12] * m[5] * m[10] + m[12] * m[6] * m[9]
        inv[1] = -m[1] * m[10] * m[15] + m[1] * m[11] * m[14] + m[9] * m[2] * m[15] - m[9] * m[3] * m[14] - m[13] * m[2] * m[11] + m[13] * m[3] * m[10]
        inv[5] = m[0] * m[10] * m[15] - m[0] * m[11] * m[14] - m[8] * m[2] * m[15] + m[8] * m[3] * m[14] + m[12] * m[2] * m[11] - m[12] * m[3] * m[10]
        inv[9] = -m[0] * m[9] * m[15] + m[0] * m[11] * m[13] + m[8] * m[1] * m[15] - m[8] * m[3] * m[13] - m[12] * m[1] * m[11] + m[12] * m[3] * m[9]
        inv[13] = m[0] * m[9] * m[14] - m[0] * m[10] * m[13] - m[8] * m[1] * m[14] + m[8] * m[2] * m[13] + m[12] * m[1] * m[10] - m[12] * m[2] * m[9]
        inv[2] = m[1] * m[6] * m[15] - m[1] * m[7] * m[14] - m[5] * m[2] * m[15] + m[5] * m[3] * m[14] + m[13] * m[2] * m[7] - m[13] * m[3] * m[6]
        inv[6] = -m[0] * m[6] * m[15] + m[0] * m[7] * m[14] + m[4] * m[2] * m[15] - m[4] * m[3] * m[14] - m[12] * m[2] * m[7] + m[12] * m[3] * m[6]
        inv[10] = m[0] * m[5] * m[15] - m[0] * m[7] * m[13] - m[4] * m[1] * m[15] + m[4] * m[3] * m[13] + m[12] * m[1] * m[7] - m[12] * m[3] * m[5]
        inv[14] = -m[0] * m[5] * m[14] + m[0] * m[6] * m[13] + m[4] * m[1] * m[14] - m[4] * m[2] * m[13] - m[12] * m[1] * m[6] + m[12] * m[2] * m[5]
        inv[3] = -m[1] * m[6] * m[11] + m[1] * m[7] * m[10] + m[5] * m[2] * m[11] - m[5] * m[3] * m[10] - m[9] * m[2] * m[7] + m[9] * m[3] * m[6]
        inv[7] = m[0] * m[6] * m[11] - m[0] * m[7] * m[10] - m[4] * m[2] * m[11] + m[4] * m[3] * m[10] + m[8] * m[2] * m[7] - m[8] * m[3] * m[6]
        inv[11] = -m[0] * m[5] * m[11] + m[0] * m[7] * m[9] + m[4] * m[1] * m[11] - m[4] * m[3] * m[9] - m[8] * m[1] * m[7] + m[8] * m[3] * m[5]
        inv[15] = m[0] * m[5] * m[10] - m[0] * m[6] * m[9] - m[4] * m[1] * m[10] + m[4] * m[2] * m[9] + m[8] * m[1] * m[6] - m[8] * m[2] * m[5]

        val det = m[0] * inv[0] + m[1] * inv[4] + m[2] * inv[8] + m[3] * inv[12]
        if (abs(det) < 1e-10f) return IDENTITY
        val invDet = 1f / det
        for (i in 0 until 16) inv[i] *= invDet
        return Mat4(inv)
    }

    fun copy(): Mat4 = Mat4(m.copyOf())

    companion object {
        val IDENTITY = Mat4()

        fun translation(v: Vec3): Mat4 = Mat4(
            floatArrayOf(
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, 1f, 0f,
                v.x, v.y, v.z, 1f
            )
        )

        fun trs(t: Vec3, r: Quat, s: Vec3): Mat4 {
            val q = r.normalized()
            val xx = q.x * q.x
            val yy = q.y * q.y
            val zz = q.z * q.z
            val xy = q.x * q.y
            val xz = q.x * q.z
            val yz = q.y * q.z
            val wx = q.w * q.x
            val wy = q.w * q.y
            val wz = q.w * q.z

            return Mat4(
                floatArrayOf(
                    (1f - 2f * (yy + zz)) * s.x,
                    (2f * (xy + wz)) * s.x,
                    (2f * (xz - wy)) * s.x,
                    0f,

                    (2f * (xy - wz)) * s.y,
                    (1f - 2f * (xx + zz)) * s.y,
                    (2f * (yz + wx)) * s.y,
                    0f,

                    (2f * (xz + wy)) * s.z,
                    (2f * (yz - wx)) * s.z,
                    (1f - 2f * (xx + yy)) * s.z,
                    0f,

                    t.x, t.y, t.z, 1f
                )
            )
        }

        fun perspective(fovYDeg: Float, aspect: Float, near: Float, far: Float): Mat4 {
            val f = 1f / tan(fovYDeg * PI.toFloat() / 360f)
            val nf = 1f / (near - far)
            return Mat4(
                floatArrayOf(
                    f / max(0.01f, aspect), 0f, 0f, 0f,
                    0f, f, 0f, 0f,
                    0f, 0f, (far + near) * nf, -1f,
                    0f, 0f, 2f * far * near * nf, 0f
                )
            )
        }

        fun lookAt(eye: Vec3, center: Vec3, up: Vec3): Mat4 {
            val f = (center - eye).normalized()
            val s = f.cross(up).normalized()
            val u = s.cross(f)
            return Mat4(
                floatArrayOf(
                    s.x, u.x, -f.x, 0f,
                    s.y, u.y, -f.y, 0f,
                    s.z, u.z, -f.z, 0f,
                    -s.dot(eye), -u.dot(eye), f.dot(eye), 1f
                )
            )
        }
    }
}

data class Ray3D(val origin: Vec3, val direction: Vec3)

fun unprojectScreenRay(
    touchX: Float,
    touchY: Float,
    viewportWidth: Float,
    viewportHeight: Float,
    viewProjMatrix: Mat4
): Ray3D {
    val ndcX = (2f * touchX) / max(1f, viewportWidth) - 1f
    val ndcY = 1f - (2f * touchY) / max(1f, viewportHeight)
    val invVP = viewProjMatrix.inverted()
    val nearWorld = invVP.transformPoint(Vec3(ndcX, ndcY, -1f))
    val farWorld = invVP.transformPoint(Vec3(ndcX, ndcY, 1f))
    return Ray3D(nearWorld, (farWorld - nearWorld).normalized())
}

fun rayPointDistance(ray: Ray3D, point: Vec3): Float {
    val toPoint = point - ray.origin
    val proj = max(0f, toPoint.dot(ray.direction))
    val closest = ray.origin + ray.direction * proj
    return closest.distanceTo(point)
}

fun projectToScreen(
    worldPoint: Vec3,
    viewProjMatrix: Mat4,
    viewportWidth: Float,
    viewportHeight: Float
): Pair<Float, Float>? {
    val m = viewProjMatrix.m
    val x = m[0] * worldPoint.x + m[4] * worldPoint.y + m[8] * worldPoint.z + m[12]
    val y = m[1] * worldPoint.x + m[5] * worldPoint.y + m[9] * worldPoint.z + m[13]
    val w = m[3] * worldPoint.x + m[7] * worldPoint.y + m[11] * worldPoint.z + m[15]
    if (w <= 1e-4f) return null
    val ndcX = x / w
    val ndcY = y / w
    val sx = (ndcX + 1f) * 0.5f * viewportWidth
    val sy = (1f - ndcY) * 0.5f * viewportHeight
    return sx to sy
}

fun rayTriangleIntersect(ray: Ray3D, v0: Vec3, v1: Vec3, v2: Vec3): Float? {
    val eps = 1e-6f
    val e1 = v1 - v0
    val e2 = v2 - v0
    val h = ray.direction.cross(e2)
    val a = e1.dot(h)
    if (a > -eps && a < eps) return null
    val f = 1f / a
    val s = ray.origin - v0
    val u = f * s.dot(h)
    if (u < 0f || u > 1f) return null
    val q = s.cross(e1)
    val v = f * ray.direction.dot(q)
    if (v < 0f || u + v > 1f) return null
    val t = f * e2.dot(q)
    return if (t > eps) t else null
}

fun clamp01(v: Float): Float = min(1f, max(0f, v))
