export class Vec3 {
  constructor(x = 0, y = 0, z = 0) {
    this.x = x;
    this.y = y;
    this.z = z;
  }
  add(o) { return new Vec3(this.x + o.x, this.y + o.y, this.z + o.z); }
  sub(o) { return new Vec3(this.x - o.x, this.y - o.y, this.z - o.z); }
  scale(s) { return new Vec3(this.x * s, this.y * s, this.z * s); }
  neg() { return new Vec3(-this.x, -this.y, -this.z); }
  dot(o) { return this.x * o.x + this.y * o.y + this.z * o.z; }
  cross(o) {
    return new Vec3(
      this.y * o.z - this.z * o.y,
      this.z * o.x - this.x * o.z,
      this.x * o.y - this.y * o.x
    );
  }
  lengthSq() { return this.x * this.x + this.y * this.y + this.z * this.z; }
  lengthSquared() { return this.x * this.x + this.y * this.y + this.z * this.z; }
  length() { return Math.hypot(this.x, this.y, this.z); }
  normalized() {
    const l = this.length();
    return l > 1e-7 ? new Vec3(this.x / l, this.y / l, this.z / l) : new Vec3(0, 1, 0);
  }
  distanceTo(o) { return Math.hypot(this.x - o.x, this.y - o.y, this.z - o.z); }
  lerp(o, t) {
    return new Vec3(
      this.x + (o.x - this.x) * t,
      this.y + (o.y - this.y) * t,
      this.z + (o.z - this.z) * t
    );
  }
  clone() { return new Vec3(this.x, this.y, this.z); }
}

export class Quat {
  constructor(x = 0, y = 0, z = 0, w = 1) {
    this.x = x; this.y = y; this.z = z; this.w = w;
  }
  normalized() {
    const l = Math.hypot(this.x, this.y, this.z, this.w);
    return l > 1e-7 ? new Quat(this.x / l, this.y / l, this.z / l, this.w / l) : new Quat(0, 0, 0, 1);
  }
  mul(o) {
    return new Quat(
      this.w * o.x + this.x * o.w + this.y * o.z - this.z * o.y,
      this.w * o.y - this.x * o.z + this.y * o.w + this.z * o.x,
      this.w * o.z + this.x * o.y - this.y * o.x + this.z * o.w,
      this.w * o.w - this.x * o.x - this.y * o.y - this.z * o.z
    ).normalized();
  }
  conjugate() { return new Quat(-this.x, -this.y, -this.z, this.w); }
  rotate(v) {
    const qv = new Vec3(this.x, this.y, this.z);
    const uv = qv.cross(v);
    const uuv = qv.cross(uv);
    return v.add(uv.scale(this.w).add(uuv).scale(2));
  }
  toEulerDeg() {
    const q = this.normalized();
    const sinr = 2 * (q.w * q.x + q.y * q.z);
    const cosr = 1 - 2 * (q.x * q.x + q.y * q.y);
    const rx = Math.atan2(sinr, cosr);

    const sinp = 2 * (q.w * q.y - q.z * q.x);
    const ry = Math.abs(sinp) >= 1 ? Math.sign(sinp) * (Math.PI / 2) : Math.asin(sinp);

    const siny = 2 * (q.w * q.z + q.x * q.y);
    const cosy = 1 - 2 * (q.y * q.y + q.z * q.z);
    const rz = Math.atan2(siny, cosy);

    const r2d = 180 / Math.PI;
    return new Vec3(rx * r2d, ry * r2d, rz * r2d);
  }
  slerp(to, t) {
    let dot = this.x * to.x + this.y * to.y + this.z * to.z + this.w * to.w;
    let b = to;
    if (dot < 0) {
      dot = -dot;
      b = new Quat(-to.x, -to.y, -to.z, -to.w);
    }
    if (dot > 0.9995) {
      return new Quat(
        this.x + t * (b.x - this.x),
        this.y + t * (b.y - this.y),
        this.z + t * (b.z - this.z),
        this.w + t * (b.w - this.w)
      ).normalized();
    }
    const theta0 = Math.acos(Math.max(-1, Math.min(1, dot)));
    const theta = theta0 * t;
    const sinTheta = Math.sin(theta);
    const sinTheta0 = Math.sin(theta0);
    const s0 = Math.cos(theta) - dot * sinTheta / sinTheta0;
    const s1 = sinTheta / sinTheta0;
    return new Quat(
      s0 * this.x + s1 * b.x,
      s0 * this.y + s1 * b.y,
      s0 * this.z + s1 * b.z,
      s0 * this.w + s1 * b.w
    ).normalized();
  }
  clone() { return new Quat(this.x, this.y, this.z, this.w); }

  static fromEulerDeg(rxDeg, ryDeg, rzDeg) {
    const d2r = Math.PI / 180;
    const hx = rxDeg * d2r * 0.5;
    const hy = ryDeg * d2r * 0.5;
    const hz = rzDeg * d2r * 0.5;
    const cr = Math.cos(hx), sr = Math.sin(hx);
    const cp = Math.cos(hy), sp = Math.sin(hy);
    const cy = Math.cos(hz), sy = Math.sin(hz);
    return new Quat(
      sr * cp * cy - cr * sp * sy,
      cr * sp * cy + sr * cp * sy,
      cr * cp * sy - sr * sp * cy,
      cr * cp * cy + sr * sp * sy
    ).normalized();
  }

  static fromAxisAngle(axis, angleDeg) {
    const n = axis.normalized();
    const half = angleDeg * (Math.PI / 360);
    const s = Math.sin(half);
    return new Quat(n.x * s, n.y * s, n.z * s, Math.cos(half)).normalized();
  }

  static fromRotationMatrix(m00, m01, m02, m10, m11, m12, m20, m21, m22) {
    const trace = m00 + m11 + m22;
    if (trace > 0) {
      const s = Math.sqrt(trace + 1) * 2;
      return new Quat((m21 - m12) / s, (m02 - m20) / s, (m10 - m01) / s, 0.25 * s).normalized();
    } else if (m00 > m11 && m00 > m22) {
      const s = Math.sqrt(Math.max(1e-7, 1 + m00 - m11 - m22)) * 2;
      return new Quat(0.25 * s, (m01 + m10) / s, (m02 + m20) / s, (m21 - m12) / s).normalized();
    } else if (m11 > m22) {
      const s = Math.sqrt(Math.max(1e-7, 1 + m11 - m00 - m22)) * 2;
      return new Quat((m01 + m10) / s, 0.25 * s, (m12 + m21) / s, (m02 - m20) / s).normalized();
    } else {
      const s = Math.sqrt(Math.max(1e-7, 1 + m22 - m00 - m11)) * 2;
      return new Quat((m02 + m20) / s, (m12 + m21) / s, 0.25 * s, (m10 - m01) / s).normalized();
    }
  }
}

export class Mat4 {
  constructor(arr) {
    this.m = arr ? new Float32Array(arr) : new Float32Array([
      1, 0, 0, 0,
      0, 1, 0, 0,
      0, 0, 1, 0,
      0, 0, 0, 1
    ]);
  }
  clone() { return new Mat4(this.m); }

  mul(o) {
    const a = this.m, b = o.m, out = new Float32Array(16);
    for (let col = 0; col < 4; col++) {
      const c4 = col * 4;
      const b0 = b[c4], b1 = b[c4 + 1], b2 = b[c4 + 2], b3 = b[c4 + 3];
      out[c4] = a[0] * b0 + a[4] * b1 + a[8] * b2 + a[12] * b3;
      out[c4 + 1] = a[1] * b0 + a[5] * b1 + a[9] * b2 + a[13] * b3;
      out[c4 + 2] = a[2] * b0 + a[6] * b1 + a[10] * b2 + a[14] * b3;
      out[c4 + 3] = a[3] * b0 + a[7] * b1 + a[11] * b2 + a[15] * b3;
    }
    return new Mat4(out);
  }

  transformPoint(v) {
    const m = this.m;
    const x = m[0] * v.x + m[4] * v.y + m[8] * v.z + m[12];
    const y = m[1] * v.x + m[5] * v.y + m[9] * v.z + m[13];
    const z = m[2] * v.x + m[6] * v.y + m[10] * v.z + m[14];
    const w = m[3] * v.x + m[7] * v.y + m[11] * v.z + m[15];
    if (Math.abs(w) > 1e-7 && Math.abs(w - 1) > 1e-6) {
      return new Vec3(x / w, y / w, z / w);
    }
    return new Vec3(x, y, z);
  }

  transformDirection(v) {
    const m = this.m;
    return new Vec3(
      m[0] * v.x + m[4] * v.y + m[8] * v.z,
      m[1] * v.x + m[5] * v.y + m[9] * v.z,
      m[2] * v.x + m[6] * v.y + m[10] * v.z
    );
  }

  extractTranslation() {
    return new Vec3(this.m[12], this.m[13], this.m[14]);
  }

  decomposeTRS() {
    const m = this.m;
    const t = new Vec3(m[12], m[13], m[14]);
    let sx = Math.hypot(m[0], m[1], m[2]);
    const sy = Math.hypot(m[4], m[5], m[6]);
    const sz = Math.hypot(m[8], m[9], m[10]);
    const det = m[0] * (m[5] * m[10] - m[9] * m[6]) -
      m[4] * (m[1] * m[10] - m[9] * m[2]) +
      m[8] * (m[1] * m[6] - m[5] * m[2]);
    if (det < 0) sx = -sx;
    const isx = Math.abs(sx) > 1e-7 ? 1 / sx : 0;
    const isy = Math.abs(sy) > 1e-7 ? 1 / sy : 0;
    const isz = Math.abs(sz) > 1e-7 ? 1 / sz : 0;
    const r = Quat.fromRotationMatrix(
      m[0] * isx, m[4] * isy, m[8] * isz,
      m[1] * isx, m[5] * isy, m[9] * isz,
      m[2] * isx, m[6] * isy, m[10] * isz
    );
    return { t, r, s: new Vec3(sx, sy, sz) };
  }

  inverted() {
    const m = this.m;
    const inv = new Float32Array(16);
    inv[0] = m[5]*m[10]*m[15] - m[5]*m[11]*m[14] - m[9]*m[6]*m[15] + m[9]*m[7]*m[14] + m[13]*m[6]*m[11] - m[13]*m[7]*m[10];
    inv[4] = -m[4]*m[10]*m[15] + m[4]*m[11]*m[14] + m[8]*m[6]*m[15] - m[8]*m[7]*m[14] - m[12]*m[6]*m[11] + m[12]*m[7]*m[10];
    inv[8] = m[4]*m[9]*m[15] - m[4]*m[11]*m[13] - m[8]*m[5]*m[15] + m[8]*m[7]*m[13] + m[12]*m[5]*m[11] - m[12]*m[7]*m[9];
    inv[12] = -m[4]*m[9]*m[14] + m[4]*m[10]*m[13] + m[8]*m[5]*m[14] - m[8]*m[6]*m[13] - m[12]*m[5]*m[10] + m[12]*m[6]*m[9];
    inv[1] = -m[1]*m[10]*m[15] + m[1]*m[11]*m[14] + m[9]*m[2]*m[15] - m[9]*m[3]*m[14] - m[13]*m[2]*m[11] + m[13]*m[3]*m[10];
    inv[5] = m[0]*m[10]*m[15] - m[0]*m[11]*m[14] - m[8]*m[2]*m[15] + m[8]*m[3]*m[14] + m[12]*m[2]*m[11] - m[12]*m[3]*m[10];
    inv[9] = -m[0]*m[9]*m[15] + m[0]*m[11]*m[13] + m[8]*m[1]*m[15] - m[8]*m[3]*m[13] - m[12]*m[1]*m[11] + m[12]*m[3]*m[9];
    inv[13] = m[0]*m[9]*m[14] - m[0]*m[10]*m[13] - m[8]*m[1]*m[14] + m[8]*m[2]*m[13] + m[12]*m[1]*m[10] - m[12]*m[2]*m[9];
    inv[2] = m[1]*m[6]*m[15] - m[1]*m[7]*m[14] - m[5]*m[2]*m[15] + m[5]*m[3]*m[14] + m[13]*m[2]*m[7] - m[13]*m[3]*m[6];
    inv[6] = -m[0]*m[6]*m[15] + m[0]*m[7]*m[14] + m[4]*m[2]*m[15] - m[4]*m[3]*m[14] - m[12]*m[2]*m[7] + m[12]*m[3]*m[6];
    inv[10] = m[0]*m[5]*m[15] - m[0]*m[7]*m[13] - m[4]*m[1]*m[15] + m[4]*m[3]*m[13] + m[12]*m[1]*m[7] - m[12]*m[3]*m[5];
    inv[14] = -m[0]*m[5]*m[14] + m[0]*m[6]*m[13] + m[4]*m[1]*m[14] - m[4]*m[2]*m[13] - m[12]*m[1]*m[6] + m[12]*m[2]*m[5];
    inv[3] = -m[1]*m[6]*m[11] + m[1]*m[7]*m[10] + m[5]*m[2]*m[11] - m[5]*m[3]*m[10] - m[9]*m[2]*m[7] + m[9]*m[3]*m[6];
    inv[7] = m[0]*m[6]*m[11] - m[0]*m[7]*m[10] - m[4]*m[2]*m[11] + m[4]*m[3]*m[10] + m[8]*m[2]*m[7] - m[8]*m[3]*m[6];
    inv[11] = -m[0]*m[5]*m[11] + m[0]*m[7]*m[9] + m[4]*m[1]*m[11] - m[4]*m[3]*m[9] - m[8]*m[1]*m[7] + m[8]*m[3]*m[5];
    inv[15] = m[0]*m[5]*m[10] - m[0]*m[6]*m[9] - m[4]*m[1]*m[10] + m[4]*m[2]*m[9] + m[8]*m[1]*m[6] - m[8]*m[2]*m[5];
    const det = m[0] * inv[0] + m[1] * inv[4] + m[2] * inv[8] + m[3] * inv[12];
    if (Math.abs(det) < 1e-10) return new Mat4();
    const id = 1 / det;
    for (let i = 0; i < 16; i++) inv[i] *= id;
    return new Mat4(inv);
  }

  static translation(v) {
    return new Mat4([1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, v.x, v.y, v.z, 1]);
  }

  static trs(t, r, s) {
    const q = r.normalized();
    const xx = q.x * q.x, yy = q.y * q.y, zz = q.z * q.z;
    const xy = q.x * q.y, xz = q.x * q.z, yz = q.y * q.z;
    const wx = q.w * q.x, wy = q.w * q.y, wz = q.w * q.z;
    return new Mat4([
      (1 - 2 * (yy + zz)) * s.x, (2 * (xy + wz)) * s.x, (2 * (xz - wy)) * s.x, 0,
      (2 * (xy - wz)) * s.y, (1 - 2 * (xx + zz)) * s.y, (2 * (yz + wx)) * s.y, 0,
      (2 * (xz + wy)) * s.z, (2 * (yz - wx)) * s.z, (1 - 2 * (xx + yy)) * s.z, 0,
      t.x, t.y, t.z, 1
    ]);
  }

  static perspective(fovYDeg, aspect, near, far) {
    const f = 1 / Math.tan(fovYDeg * Math.PI / 360);
    const nf = 1 / (near - far);
    return new Mat4([
      f / Math.max(0.01, aspect), 0, 0, 0,
      0, f, 0, 0,
      0, 0, (far + near) * nf, -1,
      0, 0, 2 * far * near * nf, 0
    ]);
  }

  static lookAt(eye, center, up) {
    const f = center.sub(eye).normalized();
    const s = f.cross(up).normalized();
    const u = s.cross(f);
    return new Mat4([
      s.x, u.x, -f.x, 0,
      s.y, u.y, -f.y, 0,
      s.z, u.z, -f.z, 0,
      -s.dot(eye), -u.dot(eye), f.dot(eye), 1
    ]);
  }
}

export function projectToScreen(worldPoint, viewProj, width, height) {
  const m = viewProj.m;
  const x = m[0] * worldPoint.x + m[4] * worldPoint.y + m[8] * worldPoint.z + m[12];
  const y = m[1] * worldPoint.x + m[5] * worldPoint.y + m[9] * worldPoint.z + m[13];
  const w = m[3] * worldPoint.x + m[7] * worldPoint.y + m[11] * worldPoint.z + m[15];
  if (w <= 1e-4) return null;
  const ndcX = x / w;
  const ndcY = y / w;
  return {
    x: (ndcX + 1) * 0.5 * width,
    y: (1 - ndcY) * 0.5 * height
  };
}

export function unprojectScreenRay(touchX, touchY, width, height, viewProj) {
  const ndcX = (2 * touchX) / Math.max(1, width) - 1;
  const ndcY = 1 - (2 * touchY) / Math.max(1, height);
  const invVP = viewProj.inverted();
  const nearW = invVP.transformPoint(new Vec3(ndcX, ndcY, -1));
  const farW = invVP.transformPoint(new Vec3(ndcX, ndcY, 1));
  return { origin: nearW, direction: farW.sub(nearW).normalized() };
}

export function rayTriangleIntersect(ray, v0, v1, v2) {
  const eps = 1e-6;
  const e1 = v1.sub(v0);
  const e2 = v2.sub(v0);
  const h = ray.direction.cross(e2);
  const a = e1.dot(h);
  if (a > -eps && a < eps) return null;
  const f = 1 / a;
  const s = ray.origin.sub(v0);
  const u = f * s.dot(h);
  if (u < 0 || u > 1) return null;
  const q = s.cross(e1);
  const v = f * ray.direction.dot(q);
  if (v < 0 || u + v > 1) return null;
  const t = f * e2.dot(q);
  return t > eps ? t : null;
}
