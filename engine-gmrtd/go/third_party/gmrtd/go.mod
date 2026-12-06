module github.com/gmrtd/gmrtd

go 1.26.10

require (
	github.com/aead/cmac v0.0.0-20160719120800-7af84192f0b1
	github.com/fxamacker/cbor/v2 v2.10.0
	github.com/alvaroq/nfc-document-reader/engine-gmrtd/go/third_party/brainpool v0.0.0
)

require github.com/x448/float16 v0.8.4 // indirect

replace github.com/alvaroq/nfc-document-reader/engine-gmrtd/go/third_party/brainpool => ../brainpool
