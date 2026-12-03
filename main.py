import kivy
from kivy.app import App
from kivy.uix.label import Label

class S(App):
    def build(self):
        return Label(text='Hello from PyApp Builder')

S().run()
