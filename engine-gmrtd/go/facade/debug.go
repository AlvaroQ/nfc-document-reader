//go:build facadedebug

package facade

// DebugNotes returns gmrtd's error texts. They can carry document data, so
// this exists only in builds tagged facadedebug (desktop test tooling with
// synthetic documents), never in the mobile binding.
func (r *Result) DebugNotes() []string { return r.notes }
