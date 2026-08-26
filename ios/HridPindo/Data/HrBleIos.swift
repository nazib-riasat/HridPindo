import Foundation
import CoreBluetooth
import Shared

/*
 CoreBluetooth half of the vendor-neutral GATT Heart Rate client (plan §4.1)
 — the iOS sibling of android/.../data/ble/HrBle.kt. Scans filtered on the
 standard Heart Rate Service (0x180D), subscribes to 0x2A37, reads battery
 0x2A19, and parses every notification with the SHARED HrParser (identical
 bytes → identical numbers on both platforms). Works with the Polar H10,
 Movesense HR+, or any compliant strap — no vendor SDK.

 Background: Info.plist declares UIBackgroundModes bluetooth-central and the
 manager uses a restore identifier, so an in-session strap keeps delivering
 notifications while backgrounded/locked (plan §4.1 iOS path). iOS kills
 restoration on user force-quit — that limit is inherent to the platform.
 */
struct ScanHit: Identifiable {
    let id: UUID
    let name: String?
    let rssi: Int
}

enum HrConnStateIos {
    case disconnected, scanning, connecting, streaming, reconnecting
}

final class HrBleIos: NSObject, ObservableObject {
    static let shared = HrBleIos()

    @Published var state: HrConnStateIos = .disconnected
    @Published var scanHits: [ScanHit] = []
    @Published var latest: HrMeasurement?
    @Published var battery: Int?
    @Published var deviceName: String?
    @Published var bluetoothOn = false

    /// Every parsed notification with its arrival wall-clock ms (session recorders subscribe).
    var onSample: ((Int64, HrMeasurement) -> Void)?

    private var central: CBCentralManager!
    private var peripheral: CBPeripheral?
    private var wantConnection = false
    private var discovered: [UUID: CBPeripheral] = [:]

    private let hrService = CBUUID(string: "180D")
    private let hrMeasurementChar = CBUUID(string: "2A37")
    private let batteryService = CBUUID(string: "180F")
    private let batteryChar = CBUUID(string: "2A19")

    override private init() {
        super.init()
        central = CBCentralManager(
            delegate: self,
            queue: .main,
            options: [CBCentralManagerOptionRestoreIdentifierKey: "hridpindo.hrble"]
        )
    }

    func startScan() {
        guard central.state == .poweredOn else { return }
        scanHits = []
        discovered = [:]
        state = .scanning
        central.scanForPeripherals(withServices: [hrService])
    }

    func stopScan() {
        central.stopScan()
        if state == .scanning { state = .disconnected }
    }

    func connect(id: UUID) {
        guard let p = discovered[id] ?? retrieve(id: id) else { return }
        central.stopScan()
        wantConnection = true
        peripheral = p
        p.delegate = self
        state = .connecting
        central.connect(p)
    }

    /// Reconnect a saved strap by identifier (the CoreBluetooth pending-connect
    /// idiom: iOS completes the connect whenever the strap reappears).
    func reconnectSaved(idString: String) {
        guard state == .disconnected, let id = UUID(uuidString: idString) else { return }
        connect(id: id)
    }

    func disconnect() {
        wantConnection = false
        if let p = peripheral { central.cancelPeripheralConnection(p) }
        peripheral = nil
        state = .disconnected
        latest = nil
        battery = nil
    }

    private func retrieve(id: UUID) -> CBPeripheral? {
        central.retrievePeripherals(withIdentifiers: [id]).first
    }
}

extension HrBleIos: CBCentralManagerDelegate, CBPeripheralDelegate {
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        bluetoothOn = central.state == .poweredOn
        if central.state != .poweredOn { state = .disconnected }
    }

    func centralManager(_ central: CBCentralManager, willRestoreState dict: [String: Any]) {
        // Relaunched into the background to keep a strap link alive.
        if let restored = (dict[CBCentralManagerRestoredStatePeripheralsKey] as? [CBPeripheral])?.first {
            peripheral = restored
            restored.delegate = self
            wantConnection = true
        }
    }

    func centralManager(
        _ central: CBCentralManager, didDiscover peripheral: CBPeripheral,
        advertisementData: [String: Any], rssi RSSI: NSNumber
    ) {
        discovered[peripheral.identifier] = peripheral
        let hit = ScanHit(id: peripheral.identifier, name: peripheral.name, rssi: RSSI.intValue)
        if let i = scanHits.firstIndex(where: { $0.id == hit.id }) { scanHits[i] = hit } else { scanHits.append(hit) }
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        deviceName = peripheral.name
        peripheral.discoverServices([hrService, batteryService])
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        latest = nil
        if wantConnection {
            // Auto-reconnect: leave a pending connect in place (parity with
            // HrBle.kt's autoConnect re-acquisition).
            state = .reconnecting
            central.connect(peripheral)
        } else {
            state = .disconnected
        }
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        if wantConnection { central.connect(peripheral) } else { state = .disconnected }
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        peripheral.services?.forEach { svc in
            if svc.uuid == hrService { peripheral.discoverCharacteristics([hrMeasurementChar], for: svc) }
            if svc.uuid == batteryService { peripheral.discoverCharacteristics([batteryChar], for: svc) }
        }
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        service.characteristics?.forEach { ch in
            if ch.uuid == hrMeasurementChar { peripheral.setNotifyValue(true, for: ch) }
            if ch.uuid == batteryChar { peripheral.readValue(for: ch) }
        }
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        guard let data = characteristic.value else { return }
        if characteristic.uuid == batteryChar {
            battery = data.first.map(Int.init)
            return
        }
        guard characteristic.uuid == hrMeasurementChar else { return }
        // Shared spec-exact parser — identical numbers on Android and iOS.
        guard let m = HrParser.shared.parse(data: data.toKotlinByteArray()) else { return }
        state = .streaming
        latest = m
        onSample?(Int64(Date().timeIntervalSince1970 * 1000), m)
    }
}

extension Data {
    /// HR packets are ≤ ~24 bytes, so a per-byte copy is fine here (large blobs
    /// go through the shared IosUpload memcpy path instead).
    func toKotlinByteArray() -> KotlinByteArray {
        let arr = KotlinByteArray(size: Int32(count))
        for (i, b) in enumerated() { arr.set(index: Int32(i), value: Int8(bitPattern: b)) }
        return arr
    }
}
