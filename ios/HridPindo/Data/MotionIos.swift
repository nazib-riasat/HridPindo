import CoreMotion
import Foundation

/*
 CoreMotion half of the movement sensing — the iOS sibling of
 android/.../data/{ImuSensors,StepCounter}.kt. Streams user (gravity-removed)
 acceleration at ~50 Hz into the SHARED StsDetector (values converted g →
 m/s² to match Android's linear-accel units, which the detector thresholds
 were tuned against), and live step counts via CMPedometer for the walk tests.
 */
final class MotionIos: ObservableObject {
    private let motion = CMMotionManager()
    private let pedometer = CMPedometer()

    /// (monotonic ns, ax, ay, az) in m/s², gravity removed.
    func startAccel(_ onAccel: @escaping (Int64, Double, Double, Double) -> Void) {
        guard motion.isDeviceMotionAvailable else { return }
        motion.deviceMotionUpdateInterval = 1.0 / 50.0
        motion.startDeviceMotionUpdates(to: .main) { dm, _ in
            guard let a = dm?.userAcceleration else { return }
            let g = 9.80665
            onAccel(Int64(ProcessInfo.processInfo.systemUptime * 1_000_000_000), a.x * g, a.y * g, a.z * g)
        }
    }

    func stopAccel() { motion.stopDeviceMotionUpdates() }

    static var stepsAvailable: Bool { CMPedometer.isStepCountingAvailable() }

    /// Live cumulative steps since [from].
    func startSteps(from: Date, _ onSteps: @escaping (Int) -> Void) {
        guard CMPedometer.isStepCountingAvailable() else { return }
        pedometer.startUpdates(from: from) { data, _ in
            guard let n = data?.numberOfSteps.intValue else { return }
            DispatchQueue.main.async { onSteps(n) }
        }
    }

    func stopSteps() { pedometer.stopUpdates() }

    /// Historical steps in a window (passive-walk style queries).
    func querySteps(from: Date, to: Date, _ done: @escaping (Int?) -> Void) {
        guard CMPedometer.isStepCountingAvailable() else { return done(nil) }
        pedometer.queryPedometerData(from: from, to: to) { data, _ in
            DispatchQueue.main.async { done(data?.numberOfSteps.intValue) }
        }
    }
}
