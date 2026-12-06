//go:build facadedebug

package main

import (
	"fmt"

	"github.com/alvaroq/nfc-document-reader/engine-gmrtd/go/facade"
)

func init() {
	printNotes = func(result *facade.Result) {
		for _, note := range result.DebugNotes() {
			fmt.Printf("note=%.300s\n", note)
		}
	}
}
