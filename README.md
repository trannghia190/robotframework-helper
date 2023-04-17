# RobotFrameworkHelper
<!-- Plugin description -->
Robot Framework Plugin for PyCharm.


## Installation
* Remove/disable other plugin which have same features before install to prevent conflict.
* Install from Jetbrains Marketplace https://plugins.jetbrains.com/plugin/21066-robotframework-helper

## Features
### New:
* Support to run by pabot:
  * Go to config (Preferences > Languages & Frameworks > Robot Options --> Pabot tab) to enable and config number of processes
  * New run action will show in context menu for pabot
* Add run action in project view 

### Features
* Structure navigation 
* Syntax Highlighting
* Suggestion and find usage
  ![suggestion](docs/imgs/suggestion.png)
* ![usages](docs/imgs/find_usage1.png)
* Cases or Suites Execution
  ![marker](docs/imgs/marker.png)
* Supported Resource File
* Replace for predefined variables
* Refactoring keywords & variables
  ![refactoring](docs/imgs/refactoring.png)
* Config for default execution variables
  * Config to add variable when running testcases (--variable parameter)
  ![variable config](docs/imgs/run_variable_config.png)
* Detect run test case or tag
  ![run tag](docs/imgs/run_tag.png)
* Running with pre-config profile
  * Go to config -> add multiple set of parameters
  ![Config screen](docs/imgs/config_run_template.png)
  * In run menu will show option to run with configured set
  ![Run in context](docs/imgs/run_with_multi_template_context.png)
  ![Run in marker](docs/imgs/run_with_multi_template_marker.png)

<!-- Plugin description end -->
