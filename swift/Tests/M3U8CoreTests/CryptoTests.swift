// SPDX-License-Identifier: LicenseRef-MITNC-1.0
import XCTest
@testable import M3U8Core

final class CryptoTests: XCTestCase {
    func testRoundTripPKCS7() throws {
        let key = Data((0..<16).map { UInt8($0) })
        let iv = AES128.iv(forMediaSequence: 7)
        let plain = Data("hls-aes-128-cbc-pkcs7-roundtrip".utf8)
        let cipher = try AES128.encryptCBC(plaintext: plain, key: key, iv: iv)
        XCTAssertNotEqual(cipher, plain)
        XCTAssertEqual(cipher.count % 16, 0)
        let decoded = try AES128.decryptCBC(ciphertext: cipher, key: key, iv: iv)
        XCTAssertEqual(decoded, plain)
    }

    func testEmptyAndBlockAlignedPlaintext() throws {
        let key = Data(repeating: 0x11, count: 16)
        let iv = Data(repeating: 0x22, count: 16)
        let block = Data(repeating: 0xAB, count: 16)
        let cipher = try AES128.encryptCBC(plaintext: block, key: key, iv: iv)
        XCTAssertEqual(cipher.count, 32)
        XCTAssertEqual(try AES128.decryptCBC(ciphertext: cipher, key: key, iv: iv), block)
    }

    func testMediaSequenceIVIsBigEndian() {
        XCTAssertEqual(
            AES128.iv(forMediaSequence: 0),
            Data(repeating: 0, count: 16)
        )
        XCTAssertEqual(
            AES128.iv(forMediaSequence: 1),
            Data([0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1])
        )
        XCTAssertEqual(
            AES128.iv(forMediaSequence: 0x0102),
            Data([0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x01, 0x02])
        )
        XCTAssertEqual(
            AES128.iv(forMediaSequence: 100),
            Data([0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 100])
        )
    }

    func testParseIVHex() throws {
        let iv = try AES128.parseIV("0x0123456789ABCDEF0123456789ABCDEF")
        XCTAssertEqual(
            iv,
            Data([0x01, 0x23, 0x45, 0x67, 0x89, 0xAB, 0xCD, 0xEF, 0x01, 0x23, 0x45, 0x67, 0x89, 0xAB, 0xCD, 0xEF])
        )
        let short = try AES128.parseIV("0x1")
        XCTAssertEqual(short, Data([0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1]))
    }

    func testRejectsWrongKeyLength() {
        let iv = Data(repeating: 0, count: 16)
        XCTAssertThrowsError(try AES128.decryptCBC(ciphertext: Data(repeating: 0, count: 16), key: Data([1, 2, 3]), iv: iv))
    }

    func testDecryptFailsOnWrongIV() throws {
        let key = Data(repeating: 0x33, count: 16)
        let iv = AES128.iv(forMediaSequence: 5)
        let plain = Data("secret-segment".utf8)
        let cipher = try AES128.encryptCBC(plaintext: plain, key: key, iv: iv)
        let wrong = AES128.iv(forMediaSequence: 6)
        let decoded = try AES128.decryptCBC(ciphertext: cipher, key: key, iv: wrong)
        XCTAssertNotEqual(decoded, plain)
    }

    func testDoesNotUseKeyAsIV() throws {
        // Legacy Python used the key bytes as the IV. RFC 8216 uses the IV attribute or media sequence.
        let key = Data((0..<16).map { UInt8($0 + 1) })
        let sequenceIV = AES128.iv(forMediaSequence: 0)
        XCTAssertNotEqual(sequenceIV, key)
        let plain = Data("not-the-legacy-iv".utf8)
        let cipher = try AES128.encryptCBC(plaintext: plain, key: key, iv: sequenceIV)
        XCTAssertEqual(try AES128.decryptCBC(ciphertext: cipher, key: key, iv: sequenceIV), plain)
        let wrong = try? AES128.decryptCBC(ciphertext: cipher, key: key, iv: key)
        XCTAssertNotEqual(wrong, plain)
    }
}
