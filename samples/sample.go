// Tiny sample file to exercise the viewer's Go support.
// Shows a package declaration, imports, a struct with fields and
// methods (pointer + value receivers), an interface, a type alias,
// and package-level constants / variables / functions.

package sample

import (
	"errors"
	"fmt"
)

const MaxItems = 100

var defaultLabel = "sample"

// Shape is the common interface the samples implement.
type Shape interface {
	Area() float64
	Perimeter() float64
}

// ID is a strongly-typed identifier alias for int64.
type ID = int64

// Widget is a trivial record with a label and a bounded counter.
type Widget struct {
	Name  string
	Count int
	items []string
}

// NewWidget constructs a Widget with the given label.
func NewWidget(name string) *Widget {
	return &Widget{Name: name}
}

// Add appends an item and bumps the counter, returning the new count.
func (w *Widget) Add(item string) (int, error) {
	if len(w.items) >= MaxItems {
		return 0, errors.New("widget full")
	}
	w.items = append(w.items, item)
	w.Count++
	return w.Count, nil
}

// Label returns the widget's label with a decorative prefix.
func (w Widget) Label() string {
	return fmt.Sprintf("[%s]", w.Name)
}

// Severity is an enum-like type with the usual stringer implementation.
type Severity int

const (
	Info Severity = iota
	Warning
	Error
	Critical
)

func (s Severity) String() string {
	switch s {
	case Info:
		return "info"
	case Warning:
		return "warning"
	case Error:
		return "error"
	case Critical:
		return "critical"
	}
	return "unknown"
}
