# fish completion for booru-grabber

complete -c booru-grabber -f
complete -c booru-grabber -s h -l help -d 'Show help'
complete -c booru-grabber -l help-all -d 'Show all help options'
complete -c booru-grabber -s v -l version -d 'Show the version'
complete -c booru-grabber -l profile -x -a '(__fish_complete_directories)' -d 'Keep all settings and data in this directory'
complete -c booru-grabber -l portable -d 'Keep settings and data next to the program'
complete -c booru-grabber -l import-profile -x -a '(__fish_complete_directories)' -d 'Import a profile of the original Qt program first'
complete -c booru-grabber -l minimize -d 'Start minimized'
complete -c booru-grabber -s d -l debug -d 'Print debug messages'
