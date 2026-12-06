// Command chipclient runs the facade on a desktop against a chip served
// over TCP (the simulated chip of the test suite) and prints the result
// as key=value lines. Test tooling only: it is not part of the binding.
//
// Wire format, both ways: a 4-byte big-endian length, then the APDU.
package main

import (
	"encoding/binary"
	"encoding/hex"
	"flag"
	"fmt"
	"io"
	"net"
	"os"
	"strconv"
	"strings"

	"github.com/alvaroq/nfc-document-reader/engine-gmrtd/go/facade"
)

type tcpTransceiver struct{ conn net.Conn }

func (t *tcpTransceiver) Transceive(apdu []byte) []byte {
	var header [4]byte
	binary.BigEndian.PutUint32(header[:], uint32(len(apdu)))
	if _, err := t.conn.Write(append(header[:], apdu...)); err != nil {
		return nil
	}
	if _, err := io.ReadFull(t.conn, header[:]); err != nil {
		return nil
	}
	response := make([]byte, binary.BigEndian.Uint32(header[:]))
	if _, err := io.ReadFull(t.conn, response); err != nil {
		return nil
	}
	return response
}

var printNotes = func(*facade.Result) {}

func main() {
	address := flag.String("chip", "", "host:port of the simulated chip")
	mrz := flag.String("mrz", "", "documentNumber,dateOfBirth,dateOfExpiry")
	can := flag.String("can", "", "card access number")
	anchors := flag.String("anchors", "", "hex DER certificates, comma separated")
	maxLe := flag.Int("maxle", 0, "largest answer per command")
	bacAlways := flag.Bool("bac-always", false, "BAC after any PACE error")
	skipPace := flag.Bool("skip-pace", false, "go straight to BAC")
	skipImages := flag.Bool("skip-images", false, "leave DG2 unread")
	dataGroups := flag.String("datagroups", "1,2,11,12", "data groups to ask for, comma separated")
	flag.Parse()

	conn, err := net.Dial("tcp", *address)
	if err != nil {
		fmt.Fprintln(os.Stderr, "cannot reach the chip")
		os.Exit(2)
	}
	defer conn.Close()

	reader := facade.NewReader(&tcpTransceiver{conn: conn}, nil)
	for _, anchor := range strings.Split(*anchors, ",") {
		if anchor == "" {
			continue
		}
		der, err := hex.DecodeString(anchor)
		if err != nil || reader.AddTrustAnchor(der) != nil {
			fmt.Fprintln(os.Stderr, "bad anchor")
			os.Exit(2)
		}
	}
	if *maxLe > 0 {
		reader.SetMaxLe(*maxLe)
	}
	if *bacAlways {
		reader.AllowBacAfterAnyPaceError()
	}
	if *skipPace {
		reader.SkipPace()
	}
	for _, field := range strings.Split(*dataGroups, ",") {
		dataGroup, err := strconv.Atoi(strings.TrimSpace(field))
		if err != nil {
			fmt.Fprintln(os.Stderr, "bad data group")
			os.Exit(2)
		}
		if dataGroup != 2 || !*skipImages {
			reader.ReadDataGroup(dataGroup)
		}
	}

	var result *facade.Result
	if *can != "" {
		result = reader.ReadCan(*can)
	} else {
		parts := strings.Split(*mrz, ",")
		if len(parts) != 3 {
			fmt.Fprintln(os.Stderr, "bad key")
			os.Exit(2)
		}
		result = reader.ReadMrz(parts[0], parts[1], parts[2])
	}

	printNotes(result)
	fmt.Printf("failure=%d\n", result.Failure())
	fmt.Printf("lastSW=%04X\n", result.LastStatusWord())
	fmt.Printf("paceAttempted=%t\npaceSucceeded=%t\nbacAttempted=%t\nbacSucceeded=%t\n",
		result.PaceAttempted(), result.PaceSucceeded(), result.BacAttempted(), result.BacSucceeded())
	fmt.Printf("hashes=%d\nsignature=%d\nchain=%d\nchainReason=%d\nchip=%d\nchipReason=%d\nchipMethod=%d\n",
		result.DataGroupHashes(), result.SodSignature(), result.TrustChain(), result.TrustChainReason(),
		result.ChipAuthenticity(), result.ChipReason(), result.ChipMethod())
	fmt.Printf("aaSignature=%s\n", hex.EncodeToString(result.ActiveAuthSignature()))
	for _, id := range []int{facade.FileCardAccess, facade.FileCom, facade.FileSod, 1, 2, 11, 12, 14, 15} {
		if file := result.File(id); file != nil {
			fmt.Printf("file%d=%s\n", id, hex.EncodeToString(file))
		}
	}
}
