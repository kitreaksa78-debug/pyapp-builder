extends Node2D

func _ready() -> void:
	var l := Label.new()
	l.text = "Hello from PyApp Builder"
	l.position = Vector2(80, 120)
	add_child(l)
