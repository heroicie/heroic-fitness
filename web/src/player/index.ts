import * as THREE from 'three'
import { OrbitControls } from 'three/addons/controls/OrbitControls.js'
import { Library, type Asset, type Framing, type Header, type Sex } from './asset'
import { paintMuscles, paintSpot } from './paint'
import { Skin, type Weights } from './skin'

export { Library, readClip } from './asset'
export type { ClipHeader, Framing, Header, RigHeader, Sex } from './asset'
export { Skin } from './skin'
export type { Weights } from './skin'

export interface Mistake {
  /** The form to show, for example "tempo". */
  id: string
  /** The part of the body to look at, for example "elbow". */
  region: string
}

export interface PlayerOptions {
  /** Address of the data folder. */
  data: string
  /** Colour of the working muscles. */
  accent?: THREE.ColorRepresentation
  background?: THREE.ColorRepresentation | null
  onFrame?: (frame: number) => void
  /** A click on the body: 1 is the first muscle, 0 is none. */
  onMuscle?: (muscle: number) => void
  /** A hat on the head, or none. Can be changed later with `hat`. */
  hat?: HatKind | null
}

const FOV = 6
const GOOD = 0x03d173
const BAD = 0xff2417
const STEEL = [0xd4dcde, 0xbac1c2]
const ease = (t: number) => t * t * (3 - 2 * t)
const still = () => matchMedia('(prefers-reduced-motion: reduce)').matches

interface View {
  target: THREE.Vector3
  /** From the target to the camera, one unit long. */
  from: THREE.Vector3
  distance: number
}

interface Loaded {
  skin: Skin
  group: THREE.Group
  body: THREE.BufferGeometry
  props: [joint: number | null, object: THREE.Object3D][]
  parts: THREE.Mesh[]
  rigid: THREE.Mesh[]
  hat: THREE.Group | null
}

/** The hats the player can draw on the head. */
export type HatKind = 'santa' | 'bsj'
export const HATS: HatKind[] = ['santa', 'bsj']

/** Plays one exercise at a time in a canvas. */
export class ExercisePlayer {
  readonly library: Library
  private readonly renderer: THREE.WebGLRenderer
  private readonly scene = new THREE.Scene()
  private readonly camera = new THREE.PerspectiveCamera(FOV, 1, 0.1, 200)
  private readonly controls: OrbitControls
  private readonly size: ResizeObserver
  private readonly paint = {
    tint: { value: new THREE.Color() },
    bias: { value: 0 },
    gain: { value: 0 },
    most: { value: 0 },
  }
  private readonly accent = new THREE.Color()
  private readonly skins = new Map<Sex, Promise<THREE.Texture>>()
  private loaded: Loaded | null = null
  private request: AbortController | null = null
  private raf = 0
  private last = 0
  private clock = 0
  private running = true
  private weights: Weights = { good: 1 }
  private change: { from: Weights; to: string; time: number } | null = null
  private move: { from: View; to: View; time: number } | null = null
  private home: View | null = null
  private opacity: number[] = []
  private muscle = 0
  private mistake: Mistake | null = null
  private wrong = false
  speed = 1
  private wearing: HatKind | null = null
  private facing: number | null = null
  private crest: THREE.Texture | null = null

  /** The hat on the head, or null for none. */
  get hat() {
    return this.wearing
  }

  set hat(kind: HatKind | null) {
    this.wearing = kind
    if (this.loaded) {
      if (this.loaded.hat) this.loaded.group.remove(this.loaded.hat)
      this.loaded.hat = this.makeHat(this.loaded.skin)
      if (this.loaded.hat) this.loaded.group.add(this.loaded.hat)
      this.draw()
    }
    this.wake()
  }

  /** Looks from straight in front of the body, turned [degrees] to its left, and stops turning by itself. */
  face(degrees: number | null = 0) {
    this.facing = degrees
    if (!this.loaded) return
    this.home = this.view(this.loaded.skin.clip.header.camera)
    this.controls.autoRotate = degrees === null && !still()
    this.move = null
    this.look(this.home)
    this.wake()
  }

  private makeHat(skin: Skin) {
    const { x, z } = skin.brimHalf
    if (this.wearing === 'santa') return santaHat(x, z)
    if (this.wearing === 'bsj') {
      this.crest ??= new THREE.TextureLoader().load(`${this.options.data.replace(/\/$/, '')}/hats/bsj-crest.png`, () => this.wake())
      this.crest.colorSpace = THREE.SRGBColorSpace
      return beanie(skin, this.crest)
    }
    return null
  }

  constructor(
    readonly canvas: HTMLCanvasElement,
    private readonly options: PlayerOptions,
  ) {
    this.library = new Library(options.data.replace(/\/$/, ''))
    this.wearing = options.hat ?? null
    this.renderer = new THREE.WebGLRenderer({ canvas, antialias: true, alpha: true })
    this.renderer.setPixelRatio(Math.min(2, devicePixelRatio))
    this.setColors(options.accent ?? 0xff5a4e, options.background ?? null)
    this.scene.add(new THREE.HemisphereLight(0xffffff, 0xb9c3cf, 1.5))
    for (const [strength, ...at] of [[2.1, -2.5, 5, 3.5], [0.9, 2, 2, -3], [0.5, 1, 0, 2]]) {
      const light = new THREE.DirectionalLight(0xffffff, strength)
      light.position.set(at[0], at[1], at[2])
      this.scene.add(light)
    }
    this.controls = new OrbitControls(this.camera, canvas)
    this.controls.enablePan = false
    this.controls.autoRotateSpeed = 1
    this.controls.addEventListener('start', () => {
      this.move = null
      this.controls.autoRotate = false
    })
    this.controls.addEventListener('change', () => this.wake())
    this.size = new ResizeObserver(() => this.resize())
    this.size.observe(canvas)
    let down = [0, 0]
    canvas.addEventListener('pointerdown', (e) => (down = [e.clientX, e.clientY]))
    canvas.addEventListener('pointerup', (e) => {
      if (Math.hypot(e.clientX - down[0], e.clientY - down[1]) < 5) this.pick(e)
    })
  }

  get playing() {
    return this.running
  }

  get frame() {
    return Math.floor(this.clock)
  }

  get frames() {
    return this.loaded?.skin.frames ?? 0
  }

  get fps() {
    return this.loaded?.skin.clip.header.fps ?? 30
  }

  /** `opacity` is the strength of each muscle of the clip, from 0 to 1. */
  async load(id: string, sex: Sex, opacity: number[] = []) {
    this.request?.abort()
    const request = (this.request = new AbortController())
    const clip = await this.library.clip(id, sex, request.signal)
    const { rig, prop, stationary, pieces = [], rigid = [] } = clip.header
    const [bones, moving, fixed, texture, ...machine] = await Promise.all([
      this.library.rig(rig),
      prop ? this.library.equipment(prop) : null,
      stationary ? this.library.equipment(stationary) : null,
      this.texture(sex),
      ...[...pieces.map(([name]) => name), ...rigid].map((name) => this.library.equipment(name)),
    ])
    if (request.signal.aborted) return false
    const skin = new Skin(clip, bones)
    this.clear()

    const group = new THREE.Group()
    const body = new THREE.BufferGeometry()
    const count = skin.weld.length
    for (const [name, size] of [['position', 3], ['normal', 3], ['paint', 1]] as const) {
      body.setAttribute(name, new THREE.BufferAttribute(new Float32Array(count * size), size))
    }
    body.setAttribute('uv', new THREE.BufferAttribute(bones.array('uv', Uint16Array), 2, true))
    body.setIndex(new THREE.BufferAttribute(skin.indices, 1))
    const figure = new THREE.Mesh(body, this.skinMaterial(texture))
    figure.frustumCulled = false
    group.add(figure)

    if (fixed) group.add(equipment(fixed))
    const props: Loaded['props'] = []
    if (moving) {
      const mesh = equipment(moving)
      const joints = skin.propJoints.length ? skin.propJoints : [null]
      joints.forEach((joint, i) => props.push([joint, i ? mesh.clone() : mesh]))
      group.add(...props.map(([, object]) => object))
    }
    const parts: THREE.Mesh[] = []
    for (const part of clip.header.parts ?? []) {
      const mesh = primitive(part)
      group.add(mesh)
      if (part.length === 4) parts.push(mesh)
      else stretch(mesh, part, 4)
    }
    machine.forEach((asset, i) => {
      const mesh = equipment(asset)
      if (i < pieces.length) place(mesh, pieces[i].slice(1) as number[], 0)
      group.add(mesh)
    })
    const turning = rigid.length ? (group.children.slice(-rigid.length) as THREE.Mesh[]) : []
    if (clip.header.water) group.add(surface(clip.header.water))
    if (clip.header.shadows && !clip.header.water) group.add(floor(clip.header.shadows))
    const hat = this.makeHat(skin)
    if (hat) group.add(hat)
    this.scene.add(group)
    this.loaded = { skin, group, body, props, parts, rigid: turning, hat }

    this.clock = 0
    this.last = 0
    this.weights = { good: 1 }
    this.change = this.move = this.mistake = null
    this.wrong = false
    this.muscle = 0
    this.opacity = opacity.map((o) => 0.8 * o)
    this.home = this.view(clip.header.camera)
    this.controls.autoRotate = !still()
    this.look(this.home)
    this.draw()
    this.repaint()
    this.wake()
    return true
  }

  play() {
    this.running = true
    this.wake()
  }

  pause() {
    this.running = false
    this.wake()
  }

  seek(frame: number) {
    if (!this.frames) return
    this.clock = ((Math.round(frame) % this.frames) + this.frames) % this.frames
    this.draw()
    this.wake()
  }

  /** Show one muscle, or all of them with 0. */
  select(muscle: number) {
    this.muscle = muscle
    this.repaint()
    this.wake()
  }

  /** Move to a mistake and mark its place. `wrong` picks the mistake or the good form. */
  compare(mistake: Mistake | null, wrong = true) {
    if (!this.loaded) return
    const place = mistake?.id !== this.mistake?.id
    this.mistake = mistake
    this.wrong = Boolean(mistake) && wrong
    const to = this.wrong ? mistake!.id : 'good'
    if (still()) {
      this.change = null
      this.weights = { [to]: 1 }
      this.draw()
    } else if (this.weights[to] !== 1) {
      this.change = { from: { ...this.weights }, to, time: 0 }
    } else {
      this.change = null
    }
    if (place) {
      const guide = mistake && this.loaded.skin.clip.header.guides?.[mistake.id]
      const view = guide ? this.view(guide) : this.home
      if (view) this.go(view)
    }
    this.repaint()
    this.wake()
  }

  setColors(accent: THREE.ColorRepresentation, background: THREE.ColorRepresentation | null) {
    this.accent.set(accent)
    this.scene.background = background === null ? null : new THREE.Color(background)
    this.repaint()
    this.wake()
  }

  dispose() {
    this.request?.abort()
    cancelAnimationFrame(this.raf)
    this.size.disconnect()
    this.controls.dispose()
    this.clear()
    for (const skin of this.skins.values()) void skin.then((t) => t.dispose())
    this.renderer.dispose()
  }

  private clear() {
    if (!this.loaded) return
    this.scene.remove(this.loaded.group)
    this.loaded.group.traverse((object) => {
      if (!(object instanceof THREE.Mesh)) return
      object.geometry.dispose()
      for (const material of [object.material].flat() as THREE.Material[]) {
        if (material instanceof THREE.MeshBasicMaterial) material.map?.dispose()
        material.dispose()
      }
    })
    this.loaded = null
  }

  private texture(sex: Sex) {
    let skin = this.skins.get(sex)
    if (!skin) {
      skin = new THREE.TextureLoader().loadAsync(this.library.skin(sex)).then((texture) => {
        texture.colorSpace = THREE.SRGBColorSpace
        // The rigs count v from the top of the picture.
        texture.flipY = false
        texture.needsUpdate = true
        texture.anisotropy = 4
        return texture
      })
      skin.catch(() => this.skins.delete(sex))
      this.skins.set(sex, skin)
    }
    return skin
  }

  private skinMaterial(map: THREE.Texture) {
    const material = new THREE.MeshStandardMaterial({ map, color: 0xcad5e1, roughness: 0.6, side: THREE.DoubleSide })
    material.onBeforeCompile = (shader) => {
      for (const [name, uniform] of Object.entries(this.paint)) shader.uniforms['paint_' + name] = uniform
      shader.vertexShader = shader.vertexShader
        .replace('#include <common>', '#include <common>\nattribute float paint;\nvarying float vPaint;')
        .replace('#include <begin_vertex>', '#include <begin_vertex>\nvPaint = paint;')
      shader.fragmentShader = shader.fragmentShader
        .replace(
          '#include <common>',
          '#include <common>\nvarying float vPaint;\nuniform vec3 paint_tint;\nuniform float paint_bias, paint_gain, paint_most;',
        )
        .replace(
          '#include <map_fragment>',
          `#include <map_fragment>
          float mark = smoothstep(0.0, 1.0, clamp(paint_bias + vPaint * paint_gain, 0.0, 1.0));
          diffuseColor.rgb = mix(diffuseColor.rgb, paint_tint, paint_most * mark);`,
        )
    }
    return material
  }

  private repaint() {
    if (!this.loaded) return
    const { skin, body } = this.loaded
    const radius = this.mistake && skin.clip.header.guides?.[this.mistake.id]?.radius
    const spot = this.mistake && radius ? paintSpot(skin, this.mistake.region, radius) : null
    const weights = spot ?? paintMuscles(skin, this.opacity, this.muscle)
    const { tint, bias, gain, most } = this.paint
    if (spot) {
      tint.value.set(this.wrong ? BAD : GOOD)
      most.value = 0.9
      bias.value = 0
      gain.value = 1.2
    } else {
      tint.value.copy(this.accent)
      most.value = 0.8
      bias.value = 0
      gain.value = 1
    }
    const paint = body.getAttribute('paint') as THREE.BufferAttribute
    skin.weld.forEach((id, i) => paint.setX(i, weights[id]))
    paint.needsUpdate = true
  }

  private draw() {
    if (!this.loaded) return
    const { skin, body, props, parts, rigid, hat } = this.loaded
    skin.pose(this.frame, this.weights)
    if (hat && skin.head(hat.position, hat.quaternion)) hat.position.add(hatTop.copy(skin.brim).applyQuaternion(hat.quaternion))
    const position = body.getAttribute('position').array as Float32Array
    const normal = body.getAttribute('normal').array as Float32Array
    for (let i = 0; i < skin.weld.length; i++) {
      const k = 3 * skin.weld[i]
      for (let c = 0; c < 3; c++) {
        position[3 * i + c] = skin.points[k + c]
        normal[3 * i + c] = skin.normals[k + c]
      }
    }
    body.getAttribute('position').needsUpdate = true
    body.getAttribute('normal').needsUpdate = true
    for (const [joint, object] of props) {
      if (joint === null) object.position.copy(skin.bar)
      else skin.hold(joint, object.position, object.quaternion)
    }
    parts.forEach((part, i) => stretch(part, skin.ends, 6 * i))
    rigid.forEach((part, i) => place(part, skin.places, 7 * i))
    this.options.onFrame?.(this.frame)
  }

  private wake() {
    this.raf ||= requestAnimationFrame((time) => this.tick(time))
  }

  private tick(time: number) {
    this.raf = 0
    // A tab in the background must not jump ahead when it comes back.
    const dt = Math.min(1 / 12, this.last ? (time - this.last) / 1000 : 0)
    this.last = time
    let stale = false
    if (this.loaded) {
      if (this.change) {
        const change = this.change
        change.time += dt
        const t = Math.min(1, change.time / 0.6)
        this.weights = Object.fromEntries(Object.entries(change.from).map(([k, w]) => [k, w * (1 - ease(t))]))
        this.weights[change.to] = (this.weights[change.to] ?? 0) + ease(t)
        if (t === 1) {
          this.weights = { [change.to]: 1 }
          this.change = null
        }
        stale = true
      }
      if (this.move) {
        const move = this.move
        move.time += dt
        const t = ease(Math.min(1, move.time / 0.44))
        this.look({
          target: move.from.target.clone().lerp(move.to.target, t),
          from: move.from.from.clone().lerp(move.to.from, t).normalize(),
          distance: move.from.distance + (move.to.distance - move.from.distance) * t,
        })
        if (t === 1) this.move = null
      }
      if (this.running) {
        const before = this.frame
        const rush = this.loaded.skin.rushes ? (this.weights.tempo ?? 0) : 0
        this.clock = (this.clock + dt * this.fps * this.speed * (1 + rush)) % this.frames
        stale ||= before !== this.frame
      }
      if (stale) this.draw()
      if (this.running && !this.mistake && !this.move) this.controls.update(dt)
    }
    this.renderer.render(this.scene, this.camera)
    if (this.loaded && (this.running || this.change || this.move)) this.wake()
    else this.last = 0
  }

  private view({ center, from, height, width }: Framing): View {
    const tall = Math.max(height, width / this.camera.aspect)
    const side = this.facing === null ? null : THREE.MathUtils.degToRad(this.facing)
    const view = new THREE.Vector3(...from).normalize()
    if (side !== null) view.set(Math.sin(side), view.y, Math.cos(side)).normalize()
    return {
      target: new THREE.Vector3(...center),
      from: view,
      distance: tall / (2 * Math.tan(THREE.MathUtils.degToRad(FOV / 2))),
    }
  }

  private look({ target, from, distance }: View) {
    this.controls.target.copy(target)
    this.camera.position.copy(target).addScaledVector(from, distance)
    this.camera.lookAt(target)
  }

  private go(to: View) {
    if (still()) return this.look(to)
    const from = this.camera.position.clone().sub(this.controls.target)
    const distance = from.length()
    this.move = { from: { target: this.controls.target.clone(), from: from.normalize(), distance }, to, time: 0 }
  }

  private resize() {
    const { clientWidth, clientHeight } = this.canvas
    if (!clientWidth || !clientHeight) return
    this.renderer.setSize(clientWidth, clientHeight, false)
    this.camera.aspect = clientWidth / clientHeight
    this.camera.updateProjectionMatrix()
    const header = this.loaded?.skin.clip.header
    if (header) {
      this.home = this.view(header.camera)
      const guide = this.mistake && header.guides?.[this.mistake.id]
      this.move = null
      this.look(guide ? this.view(guide) : this.home)
    }
    this.wake()
  }

  private pick(event: PointerEvent) {
    if (!this.loaded || !this.options.onMuscle) return
    const box = this.canvas.getBoundingClientRect()
    const ray = new THREE.Raycaster()
    ray.setFromCamera(
      new THREE.Vector2(((event.clientX - box.left) / box.width) * 2 - 1, 1 - ((event.clientY - box.top) / box.height) * 2),
      this.camera,
    )
    const { points, triangles, clip } = this.loaded.skin
    const [a, b, c, hit] = [0, 0, 0, 0].map(() => new THREE.Vector3())
    let nearest = Infinity
    let muscle = 0
    let start = 0
    clip.header.counts.forEach((size, group) => {
      for (let i = start; i < start + size; i += 3) {
        a.fromArray(points, 3 * triangles[i])
        b.fromArray(points, 3 * triangles[i + 1])
        c.fromArray(points, 3 * triangles[i + 2])
        if (!ray.ray.intersectTriangle(a, b, c, false, hit)) continue
        const distance = hit.distanceTo(ray.ray.origin)
        if (distance < nearest) {
          nearest = distance
          muscle = group
        }
      }
      start += size
    })
    this.options.onMuscle(muscle)
  }
}

const hatTop = new THREE.Vector3()

/**
 * A Santa hat whose brim fits round a head [halfX] by [halfZ] across, in the axes of the rest
 * pose with the middle of the brim at the origin. The body looks towards +z, so the tip falls back.
 */
function santaHat(halfX: number, halfZ: number) {
  const red = new THREE.MeshStandardMaterial({ color: 0xc8102e, roughness: 0.85, side: THREE.DoubleSide })
  const white = new THREE.MeshStandardMaterial({ color: 0xf6f4ef, roughness: 1 })
  const hat = new THREE.Group()
  const tube = 0.2 * halfX
  // The fur rolls round the head, its inside just touching the skin.
  const ring = new THREE.TorusGeometry(1, tube, 14, 56)
  ring.rotateX(Math.PI / 2)
  const positions = ring.getAttribute('position')
  for (let i = 0; i < positions.count; i++) {
    const x = positions.getX(i)
    const z = positions.getZ(i)
    const out = Math.hypot(x, z) || 1
    const angle = Math.atan2(z, x)
    const reach = out - 1
    positions.setXYZ(i, Math.cos(angle) * (halfX + 0.6 * tube + reach), positions.getY(i), Math.sin(angle) * (halfZ + 0.6 * tube + reach))
  }
  ring.computeVertexNormals()
  const brim = new THREE.Mesh(ring, white)
  hat.add(brim)
  const r = halfX + 0.4 * tube
  const { geometry, tip } = bentCone(r, 2.9 * halfX, 1.5 * halfX, (halfZ + 0.4 * tube) / r)
  const cone = new THREE.Mesh(geometry, red)
  cone.position.y = 0.3 * tube
  hat.add(cone)
  const ball = new THREE.Mesh(new THREE.SphereGeometry(0.34 * halfX, 20, 14), white)
  ball.position.copy(tip).add(cone.position)
  hat.add(ball)
  for (const mesh of [brim, cone, ball]) mesh.frustumCulled = false
  return hat
}

/**
 * The Ballinteer St Johns beanie: black knit with a folded cuff, three orange stripes on the crown,
 * an orange and black bobble, and the club crest on the front of the cuff. Shaped over the head of
 * [skin] with a small gap, with the middle of the brim at the origin.
 */
function beanie(skin: Skin, crest: THREE.Texture) {
  const m = skin.headWidth / 0.168 // metres for a head 17 cm wide
  const top = skin.shapeHigh - skin.brim.y
  const cuffBottom = -0.04 * m
  const cuffTop = 0.035 * m
  const crownTop = top + 0.065 * m
  const around = 64
  // Heights of the rings, from the bottom of the cuff to the top, and how far each stands off the head.
  const rings: [y: number, gap: number][] = [[cuffBottom, 0.007 * m]]
  // Enough rings on the cuff to follow the head, so the crest can lie on it.
  for (let k = 0; k <= 10; k++) rings.push([cuffBottom + 0.004 * m + (k / 10) * (cuffTop - cuffBottom - 0.008 * m), CUFF * m])
  rings.push([cuffTop, 0.011 * m], [cuffTop + 0.002 * m, 0.01 * m])
  const reach = (y: number, gap: number, angle: number) => skin.headReach(Math.min(y, top - 0.004 * m), angle) + gap
  const positions: number[] = []
  const uvs: number[] = []
  const indices: number[] = []
  const add = (x: number, y: number, z: number, u: number) => {
    positions.push(x, y, z)
    uvs.push(u, (y - cuffBottom) / (crownTop - cuffBottom))
  }
  rings.forEach(([y, gap]) => {
    for (let j = 0; j <= around; j++) {
      const angle = (2 * Math.PI * j) / around
      const r = reach(y, gap, angle)
      add(Math.cos(angle) * r, y, Math.sin(angle) * r, j / around)
    }
  })
  // The crown: a stretched tube as wide as the top of the cuff, rounding over in a full dome (a
  // superellipse), never closer to the skin than [clear].
  const start = rings[rings.length - 1]
  const clear = 0.006 * m
  const steps = 28
  for (let i = 1; i <= steps; i++) {
    const theta = (i / steps) * (Math.PI / 2)
    const out = Math.cos(theta) ** (2 / 3)
    const up = Math.sin(theta) ** (2 / 3)
    const y = start[0] + (crownTop - start[0]) * up
    for (let j = 0; j <= around; j++) {
      const angle = (2 * Math.PI * j) / around
      const r = i === steps ? 0 : Math.max(reach(start[0], start[1], angle) * out, skin.headReach(y, angle) + clear)
      add(Math.cos(angle) * r, y, Math.sin(angle) * r, j / around)
    }
  }
  // The crown leans a little back, the way the knit settles on a worn beanie.
  for (let k = 0; k < positions.length; k += 3) {
    const t = Math.max(0, (positions[k + 1] - cuffTop) / (crownTop - cuffTop))
    positions[k + 2] -= 0.018 * m * t * t
  }
  const count = positions.length / 3 / (around + 1)
  for (let i = 0; i < count - 1; i++) {
    for (let j = 0; j < around; j++) {
      const k = i * (around + 1) + j
      indices.push(k, k + around + 1, k + 1, k + 1, k + around + 1, k + around + 2)
    }
  }
  const shell = new THREE.BufferGeometry()
  shell.setAttribute('position', new THREE.Float32BufferAttribute(positions, 3))
  shell.setAttribute('uv', new THREE.Float32BufferAttribute(uvs, 2))
  shell.setIndex(indices)
  shell.computeVertexNormals()
  const knit = new THREE.MeshStandardMaterial({ map: stripes((cuffTop - cuffBottom) / (crownTop - cuffBottom)), roughness: 0.95, side: THREE.DoubleSide })
  const body = new THREE.Mesh(shell, knit)
  const hat = new THREE.Group()
  hat.add(body)

  // The crest lies on the front of the cuff, following its curve both ways, a hair outside the knit.
  const tall = (cuffTop - cuffBottom) * 0.86
  const middle = (cuffTop + cuffBottom) / 2
  const onCuff = (y: number, angle: number) => reach(y, CUFF * m, angle) + 0.0008 * m
  const span = tall / onCuff(middle, Math.PI / 2)
  const badge: number[] = []
  const badgeUv: number[] = []
  const badgeIndex: number[] = []
  const cols = 16
  const rows = 10
  for (let r = 0; r <= rows; r++) {
    const y = middle + (r / rows - 0.5) * tall
    for (let c = 0; c <= cols; c++) {
      const angle = Math.PI / 2 + span * (0.5 - c / cols)
      const out = onCuff(y, angle)
      badge.push(Math.cos(angle) * out, y, Math.sin(angle) * out)
      badgeUv.push(c / cols, r / rows)
      if (r < rows && c < cols) {
        const k = r * (cols + 1) + c
        badgeIndex.push(k, k + cols + 1, k + 1, k + 1, k + cols + 1, k + cols + 2)
      }
    }
  }
  const patch = new THREE.BufferGeometry()
  patch.setAttribute('position', new THREE.Float32BufferAttribute(badge, 3))
  patch.setAttribute('uv', new THREE.Float32BufferAttribute(badgeUv, 2))
  patch.setIndex(badgeIndex)
  patch.computeVertexNormals()
  const logo = new THREE.Mesh(patch, new THREE.MeshStandardMaterial({ map: crest, transparent: true, alphaTest: 0.3, roughness: 0.7, side: THREE.DoubleSide }))
  hat.add(logo)

  const bobble = new THREE.Mesh(pompom(0.036 * m), new THREE.MeshStandardMaterial({ map: fluff(), roughness: 1 }))
  bobble.position.set(0, crownTop + 0.02 * m, -0.018 * m)
  hat.add(bobble)
  for (const mesh of [body, logo, bobble]) mesh.frustumCulled = false
  return hat
}

/** How far the cuff stands off the head, on a head 17 cm wide. */
const CUFF = 0.013
const ORANGE = '#f26f21'
const BLACK = '#17181b'
const GREY = '#8a8d92'

/** Black knit with three orange stripes on the crown, from the bottom of the cuff (v = 0) up. The cuff ends at [cuff]. */
function stripes(cuff: number) {
  const canvas = document.createElement('canvas')
  canvas.width = 64
  canvas.height = 256
  const g = canvas.getContext('2d')!
  g.fillStyle = BLACK
  g.fillRect(0, 0, 64, 256)
  // Up the crown: orange, a grey gap, orange, a black gap, orange. Canvas y runs down, v runs up.
  const crown = 1 - cuff
  const bands: [number, number, string][] = [
    [0.08, 0.2, ORANGE], [0.2, 0.25, GREY], [0.25, 0.37, ORANGE], [0.47, 0.59, ORANGE],
  ]
  for (const [a, b, colour] of bands) {
    const from = cuff + a * crown
    const to = cuff + b * crown
    g.fillStyle = colour
    g.fillRect(0, 256 * (1 - to), 64, 256 * (to - from))
  }
  // Knit ribs.
  g.fillStyle = 'rgba(255,255,255,0.05)'
  for (let x = 0; x < 64; x += 4) g.fillRect(x, 0, 1, 256)
  const texture = new THREE.CanvasTexture(canvas)
  texture.colorSpace = THREE.SRGBColorSpace
  texture.wrapS = THREE.RepeatWrapping
  texture.repeat.x = 6
  return texture
}

/** Orange, grey and black flecks, for the bobble. */
function fluff() {
  const canvas = document.createElement('canvas')
  canvas.width = canvas.height = 256
  const g = canvas.getContext('2d')!
  g.fillStyle = ORANGE
  g.fillRect(0, 0, 256, 256)
  let seed = 7
  const random = () => (seed = (seed * 16807) % 2147483647) / 2147483647
  const colours = [ORANGE, '#d8601b', GREY, '#b9bcc0', BLACK, '#2a2b2e']
  for (let i = 0; i < 2200; i++) {
    g.fillStyle = colours[Math.floor(random() * colours.length)]
    g.beginPath()
    g.ellipse(256 * random(), 256 * random(), 3 + 7 * random(), 2 + 3 * random(), 6 * random(), 0, 2 * Math.PI)
    g.fill()
  }
  const texture = new THREE.CanvasTexture(canvas)
  texture.colorSpace = THREE.SRGBColorSpace
  return texture
}

/** A fluffy ball of [radius]: a sphere with soft, uneven tufts. */
function pompom(radius: number) {
  const geometry = new THREE.IcosahedronGeometry(radius, 5)
  const position = geometry.getAttribute('position')
  const v = new THREE.Vector3()
  for (let i = 0; i < position.count; i++) {
    v.fromBufferAttribute(position, i).normalize()
    const bump = 0.06 * Math.sin(17 * v.x + 3) * Math.sin(19 * v.y + 1) * Math.sin(23 * v.z + 2) + 0.04 * Math.sin(41 * v.x * v.y + 31 * v.z)
    v.multiplyScalar(radius * (1 + bump))
    position.setXYZ(i, v.x, v.y, v.z)
  }
  geometry.computeVertexNormals()
  return geometry
}

/**
 * A cone of [radius] at its base on y = 0, [height] tall, whose tip bends [back] towards -z along a
 * curve that leaves the base straight up. [depth] stretches it front to back, like the brim.
 */
function bentCone(radius: number, height: number, back: number, depth: number) {
  const around = 32
  const along = 24
  const a = new THREE.Vector3(0, 0, 0)
  const b = new THREE.Vector3(0, 0.75 * height, 0)
  const c = new THREE.Vector3(0, height, -back)
  const point = (t: number) => new THREE.Vector3().addScaledVector(a, (1 - t) ** 2).addScaledVector(b, 2 * (1 - t) * t).addScaledVector(c, t * t)
  const tangent = (t: number) => new THREE.Vector3().subVectors(b, a).multiplyScalar(2 * (1 - t)).addScaledVector(new THREE.Vector3().subVectors(c, b), 2 * t).normalize()
  const side = new THREE.Vector3(1, 0, 0)
  const positions: number[] = []
  const indices: number[] = []
  for (let i = 0; i <= along; i++) {
    const t = i / along
    const centre = point(t)
    // The bend is in the y-z plane, so x stays sideways and the other axis turns with the curve.
    const front = new THREE.Vector3().crossVectors(side, tangent(t))
    const size = radius * Math.max(0.06, (1 - t) ** 0.9)
    for (let j = 0; j <= around; j++) {
      const angle = (2 * Math.PI * j) / around
      positions.push(
        centre.x + size * Math.cos(angle) * side.x + size * depth * Math.sin(angle) * front.x,
        centre.y + size * Math.cos(angle) * side.y + size * depth * Math.sin(angle) * front.y,
        centre.z + size * Math.cos(angle) * side.z + size * depth * Math.sin(angle) * front.z,
      )
      if (i < along && j < around) {
        const k = i * (around + 1) + j
        indices.push(k, k + around + 1, k + 1, k + 1, k + around + 1, k + around + 2)
      }
    }
  }
  const geometry = new THREE.BufferGeometry()
  geometry.setAttribute('position', new THREE.Float32BufferAttribute(positions, 3))
  geometry.setIndex(indices)
  geometry.computeVertexNormals()
  return { geometry, tip: point(1) }
}

function equipment(asset: Asset<Header>) {
  const geometry = new THREE.BufferGeometry()
  geometry.setAttribute('position', new THREE.BufferAttribute(asset.floats('positions'), 3))
  geometry.setAttribute('normal', new THREE.BufferAttribute(asset.floats('normals'), 3))
  geometry.setIndex(new THREE.BufferAttribute(asset.array('indices', Uint16Array), 1))
  let start = 0
  const materials = asset.header.colors.map((color, i) => {
    geometry.addGroup(start, asset.header.counts[i], i)
    start += asset.header.counts[i]
    return new THREE.MeshStandardMaterial({ color, roughness: 0.6, side: THREE.DoubleSide })
  })
  return new THREE.Mesh(geometry, materials)
}

/** Benches, bands and machines are made of cylinders, boxes and balls. */
function primitive([shape, width, depth, color]: number[]) {
  const geometry =
    shape === 0 ? new THREE.CylinderGeometry(0.5, 0.5, 1, 24) : shape === 1 ? new THREE.BoxGeometry() : new THREE.SphereGeometry(0.5, 24, 16)
  const roughness = STEEL.includes(color) ? 0.35 : 0.72
  const mesh = new THREE.Mesh(geometry, new THREE.MeshStandardMaterial({ color, roughness }))
  mesh.scale.set(width, 1, depth)
  return mesh
}

const up = new THREE.Vector3(0, 1, 0)
const head = new THREE.Vector3()
const tail = new THREE.Vector3()

function stretch(mesh: THREE.Mesh, ends: ArrayLike<number>, at: number) {
  tail.set(ends[at], ends[at + 1], ends[at + 2])
  head.set(ends[at + 3], ends[at + 4], ends[at + 5])
  const length = tail.distanceTo(head)
  mesh.visible = length > 0.0001
  if (!mesh.visible) return
  mesh.position.lerpVectors(tail, head, 0.5)
  mesh.scale.y = length
  mesh.quaternion.setFromUnitVectors(up, head.sub(tail).divideScalar(length))
}

function place(mesh: THREE.Mesh, at: ArrayLike<number>, i: number) {
  mesh.position.set(at[i], at[i + 1], at[i + 2])
  mesh.quaternion.set(at[i + 3], at[i + 4], at[i + 5], at[i + 6]).normalize()
}

/** The surface of a pool: see-through, so the body stays visible above and below it. */
function surface(height: number) {
  const water = new THREE.MeshStandardMaterial({ color: 0x4aa3d8, roughness: 0.15, transparent: true, opacity: 0.32, depthWrite: false, side: THREE.DoubleSide })
  const mesh = new THREE.Mesh(new THREE.PlaneGeometry(1.6, 3.3), water)
  mesh.rotation.x = -Math.PI / 2
  mesh.position.y = height
  mesh.renderOrder = 5
  return mesh
}

function floor(spots: [number, number, number, number][]) {
  const canvas = document.createElement('canvas')
  canvas.width = canvas.height = 512
  const ctx = canvas.getContext('2d')!
  for (const [x, z, radius, opacity] of spots) {
    const [cx, cy, r] = [(x + 1.25) * 204.8, (z + 1.25) * 204.8, radius * 204.8]
    const fade = ctx.createRadialGradient(cx, cy, 0, cx, cy, r)
    fade.addColorStop(0, `rgba(0, 0, 0, ${opacity})`)
    fade.addColorStop(1, 'rgba(0, 0, 0, 0)')
    ctx.fillStyle = fade
    ctx.fillRect(0, 0, 512, 512)
  }
  const map = new THREE.CanvasTexture(canvas)
  const mesh = new THREE.Mesh(
    new THREE.PlaneGeometry(2.5, 2.5),
    new THREE.MeshBasicMaterial({ map, transparent: true, depthWrite: false }),
  )
  mesh.rotation.x = -Math.PI / 2
  return mesh
}
